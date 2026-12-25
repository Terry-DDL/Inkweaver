"""Asks the Gemini API directly, with one paid request for each picture. See docs/ai-designer.md."""
import base64
import datetime
import http.client
import json
import os
import re
import socket
import ssl
import subprocess
import threading
import time
import urllib.parse
from pathlib import Path

from designer import PROMPT, Cancelled, DesignError

API = "https://generativelanguage.googleapis.com/v1beta/interactions"
ASK = "This is the drawing. Answer with the JSON object."
REFINE_PROMPT = Path(__file__).with_name("refine_prompt.md")
# Thinking counts too. A full answer (32 parts, 28 details, whole life) is about 5,000 tokens, and high thinking adds up to 8,000.
MOST_TOKENS = 20_000
# Minimum seconds remaining in the request budget to try a fallback model after a fast 429/503.
MIN_FALLBACK_SECONDS = 1.0
# Ordered fallback list: (model_id, input_usd, cached_usd, output_usd) per 1M tokens. Thinking counts as output.
# Prices from https://ai.google.dev/gemini-api/docs/pricing on 2026-12-23.
# Note: gemini-3.8-flash intro pricing ends 2026-12-31 ($1.50 / $0.15 / $7.50 starting 2027-01-01).
MODELS = (
    ("gemini-helium", 1.50, 0.075, 7.50),
    ("gemini-3.8-flash", 0.75, 0.075, 3.75),
)
MODEL = MODELS[0][0]
# Conservative input token estimate (all 12 measured drawings used 5,176 input tokens) for worst-case budget reservation.
EST_MAX_INPUT_TOKENS = 6_000
# Status codes that are surely uncharged rejections and may trigger one fallback model.
RETRYABLE_STATUSES = (429, 503)


def worst_case_usd(spec):
    _, price_in, _, price_out = spec
    return round((EST_MAX_INPUT_TOKENS * price_in + MOST_TOKENS * price_out) / 1e6, 6)

NO_KEY = """STOP: there is no Gemini API key. Store it in the keychain; the command asks for it and shows nothing:
  security add-generic-password -a "$USER" -s inkweaver-gemini -w
Elsewhere set the environment variable GEMINI_API_KEY."""


def read_key(allow_keychain=True):
    """The key stays in memory. No message here or later may contain it."""
    key = os.environ.get("GEMINI_API_KEY", "")
    if not key and allow_keychain and os.path.exists("/usr/bin/security"):
        found = subprocess.run(["/usr/bin/security", "find-generic-password", "-s", "inkweaver-gemini", "-w"], capture_output=True, text=True)
        key = found.stdout if found.returncode == 0 else ""
    key = key.strip()
    # Anything else would end up in the error text of http.client.
    if not re.fullmatch(r"[A-Za-z0-9._-]{8,200}", key):
        raise SystemExit(NO_KEY)
    return key


def trusted():
    """Certificates are always checked. Python from python.org comes without any on a Mac, so take those of the system."""
    context = ssl.create_default_context()
    if not context.cert_store_stats()["x509_ca"] and os.path.exists("/etc/ssl/cert.pem"):
        context.load_verify_locations("/etc/ssl/cert.pem")
    return context


def _effective_level(model, level):
    # gemini-3.8-flash rejects "minimal" thinking_level with a validation error.
    return "low" if level == "minimal" and model == "gemini-3.8-flash" else level


class Ledger:
    """Counts the requests of one day and the dollars of the whole period in a JSON file."""

    def __init__(self, path, daily, total_usd_limit=0.0):
        self.path, self.daily, self.total_usd_limit = Path(path), daily, float(total_usd_limit)
        self._lock = threading.Lock()
        self._check_writable()
        self._today()

    def _check_writable(self):
        try:
            self.path.parent.mkdir(parents=True, exist_ok=True)
            probe = self.path.with_suffix(".probe")
            probe.write_text("")
            probe.unlink()
            if self.path.exists() and not os.access(self.path, os.W_OK):
                raise PermissionError(13, "Permission denied")
        except OSError as e:
            raise SystemExit("STOP: ledger %s is not writable (%s). Check volume mount permissions." % (self.path, e.strerror or e.__class__.__name__))

    def _today(self):
        day = datetime.date.today().isoformat()
        try:
            kept = json.loads(self.path.read_text())
            usd = float(kept["usd"])
            kept = {
                "day": str(kept["day"]),
                "requests": int(kept["requests"]),
                "usd": usd,
                "total_usd": float(kept.get("total_usd", usd)),
            }
        except FileNotFoundError:
            kept = {"day": "", "total_usd": 0.0}
        except (ValueError, KeyError, TypeError):
            # Guessing zero would switch the brake off.
            raise SystemExit("STOP: %s cannot be read. Look at it, then delete it." % self.path)
        if kept["day"] == day:
            return kept
        return {"day": day, "requests": 0, "usd": 0.0, "total_usd": kept["total_usd"]}

    def _keep(self, entry):
        new = self.path.with_suffix(".new")
        new.write_text(json.dumps(entry))
        new.replace(self.path)

    def reserve(self, reserved_usd=0.0):
        """Counts a request and its worst-case price before sending, so crashes and timeouts stay budgeted."""
        reserved_usd = max(0.0, float(reserved_usd))
        with self._lock:
            entry = self._today()
            if self.total_usd_limit > 0 and (
                entry["total_usd"] >= self.total_usd_limit
                or (reserved_usd > 0 and entry["total_usd"] + reserved_usd > self.total_usd_limit)
            ):
                raise DesignError(429, "budget_limit")
            if entry["requests"] >= self.daily:
                raise DesignError(429, "daily_limit")
            entry["requests"] += 1
            entry["usd"] = round(entry["usd"] + reserved_usd, 6)
            entry["total_usd"] = round(entry["total_usd"] + reserved_usd, 6)
            self._keep(entry)
        return reserved_usd

    def release(self, reserved_usd=0.0):
        """Gives back one reserved place and its reserved price on uncharged refusals (429 or 503)."""
        reserved_usd = max(0.0, float(reserved_usd))
        with self._lock:
            entry = self._today()
            if entry["requests"] > 0:
                entry["requests"] -= 1
            entry["usd"] = round(max(0.0, entry["usd"] - reserved_usd), 6)
            entry["total_usd"] = round(max(0.0, entry["total_usd"] - reserved_usd), 6)
            self._keep(entry)

    def settle(self, reserved_usd, actual_usd):
        """Replaces a request's worst-case reservation with the measured price from the answer."""
        with self._lock:
            entry = self._today()
            delta = float(actual_usd) - max(0.0, float(reserved_usd))
            entry["usd"] = round(max(0.0, entry["usd"] + delta), 6)
            entry["total_usd"] = round(max(0.0, entry["total_usd"] + delta), 6)
            self._keep(entry)
            return entry

    def pay(self, usd):
        return self.settle(0.0, usd)


class ApiDesigner:
    def __init__(self, key, level, limit, ledger, url=API, models=MODELS):
        self.level, self.limit, self.ledger = level, limit, ledger
        self.models = tuple(models)
        self._key, self._url = key, urllib.parse.urlsplit(url)

    def design(self, png, gone):
        encoded_png = base64.b64encode(png).decode()
        return self._ask([
            {"type": "text", "text": ASK},
            {"type": "image", "data": encoded_png, "mime_type": "image/png"},
        ], gone)

    def refine(self, drawing_png, first_json, preview_png, gone):
        """One-pass visual self-critique: sends original drawing, 3-view render, and first JSON once (IW-65)."""
        critique = REFINE_PROMPT.read_text(encoding="utf-8")
        return self._ask([
            {"type": "text", "text": critique + "\n\nFirst answer JSON:\n" + first_json},
            {"type": "image", "data": base64.b64encode(drawing_png).decode(), "mime_type": "image/png"},
            {"type": "image", "data": base64.b64encode(preview_png).decode(), "mime_type": "image/png"},
        ], gone)

    def _ask(self, input_parts, gone):
        deadline = time.monotonic() + self.limit
        system_prompt = PROMPT.read_text(encoding="utf-8")
        last_status = 502
        for index, spec in enumerate(self.models):
            model, price_in, price_cached, price_out = spec
            remaining = deadline - time.monotonic()
            if index > 0 and remaining < MIN_FALLBACK_SECONDS:
                break
            body = json.dumps({
                "model": model,
                "system_instruction": system_prompt,
                "input": input_parts,
                "generation_config": {"thinking_level": _effective_level(model, self.level), "max_output_tokens": MOST_TOKENS},
                "response_format": {"type": "text", "mime_type": "application/json"},
                "store": False,
            })
            reserved_usd = self.ledger.reserve(worst_case_usd(spec))
            started = time.monotonic()
            status, data = self._send(body, gone, deadline)
            elapsed = time.monotonic() - started
            if status in RETRYABLE_STATUSES:
                self.ledger.release(reserved_usd)
                last_status = status
                print("refused: model=%s status=%d in %.1f s" % (model, status, elapsed), flush=True)
                continue
            return self._read(model, (price_in, price_cached, price_out), elapsed, status, data, reserved_usd)
        if last_status == 429:
            raise DesignError(429, "no_quota")
        raise DesignError(502, "upstream_failed")

    def _send(self, body, gone, deadline):
        """Sends once and never again. The request runs beside this loop, which watches the clock and the app."""
        wait_limit = max(0.1, deadline - time.monotonic())
        if self._url.scheme == "https":
            connection = http.client.HTTPSConnection(self._url.hostname, self._url.port, timeout=wait_limit + 5, context=trusted())
        else:
            connection = http.client.HTTPConnection(self._url.hostname, self._url.port, timeout=wait_limit + 5)
        result, line = [], []

        def ask():
            try:
                connection.connect()
                line.append(connection.sock)
                connection.request("POST", self._url.path, body, {"Content-Type": "application/json", "x-goog-api-key": self._key})
                reply = connection.getresponse()
                result.append((reply.status, reply.read()))
                connection.close()
            except Exception:  # Its text is upstream text. The caller only needs to know that it failed.
                result.append((0, b""))

        asking = threading.Thread(target=ask, daemon=True)
        asking.start()
        try:
            while asking.is_alive():
                asking.join(0.1)
                if asking.is_alive() and gone():
                    raise Cancelled()
                if asking.is_alive() and time.monotonic() > deadline:
                    raise DesignError(504, "too_slow")
        finally:
            if asking.is_alive():
                self._hang_up(line)
        return result[0]

    @staticmethod
    def _hang_up(line):
        """Wakes the request, so that nothing keeps running for a drawing that was dropped."""
        try:
            line[0].shutdown(socket.SHUT_RDWR)
        except (IndexError, OSError):
            pass  # Not connected yet, or closed already.

    def _read(self, model, prices, elapsed, status, data, reserved_usd=0.0):
        price_in, price_cached, price_out = prices
        try:
            answer = json.loads(data) if status == 200 else None
            usage = answer["usage"]
            tokens = [int(usage.get("total_%s_tokens" % kind) or 0) for kind in ("input", "cached", "output", "thought")]
            state = answer["status"]
            text = "".join(part.get("text", "") for step in answer.get("steps", []) if step.get("type") == "model_output"
                           for part in step.get("content", []) if part.get("type") == "text")
        except (ValueError, KeyError, TypeError, AttributeError):
            raise DesignError(502, "upstream_failed")
        fresh, cached, out = tokens[0] - tokens[1], tokens[1], tokens[2] + tokens[3]
        usd = (fresh * price_in + cached * price_cached + out * price_out) / 1e6
        day = self.ledger.settle(reserved_usd, usd)
        print("model=%s %.1f s tokens: %d in (%d cached), %d out, %d thinking, about $%.4f. Today: %d of %d requests, about $%.4f"
              % (model, elapsed, *tokens, usd, day["requests"], self.ledger.daily, day["usd"]), flush=True)
        # A cut answer goes on to the app, which keeps every whole part of it.
        if state == "incomplete" and "{" not in text:
            raise DesignError(502, "cut_off")
        if state not in ("completed", "incomplete"):
            raise DesignError(502, "upstream_failed")
        if "{" not in text:
            raise DesignError(422, "refused")
        info = {"model": model, "seconds": round(elapsed, 2), "input": tokens[0], "cached": tokens[1],
                "output": tokens[2], "thinking": tokens[3], "usd": round(usd, 6)}
        return text, info
