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
MODEL = "gemini-helium"
ASK = "This is the drawing. Answer with the JSON object."
MOST_TOKENS = 10_000
# US dollars for a million tokens, from https://ai.google.dev/gemini-api/docs/pricing on 2026-12-22. Thinking counts as output.
PRICE_IN, PRICE_CACHED, PRICE_OUT = 1.50, 0.075, 7.50

NO_KEY = """STOP: there is no Gemini API key. Store it in the keychain; the command asks for it and shows nothing:
  security add-generic-password -a "$USER" -s inkweaver-gemini -w
Elsewhere set the environment variable GEMINI_API_KEY."""


def read_key():
    """The key stays in memory. No message here or later may contain it."""
    key = os.environ.get("GEMINI_API_KEY", "")
    if not key and os.path.exists("/usr/bin/security"):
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


class Ledger:
    """Counts the requests and the money of one day in a file outside the repository."""

    def __init__(self, path, daily):
        self.path, self.daily = Path(path), daily
        self.path.parent.mkdir(parents=True, exist_ok=True)
        self._today()

    def _today(self):
        day = datetime.date.today().isoformat()
        try:
            kept = json.loads(self.path.read_text())
            kept = {"day": str(kept["day"]), "requests": int(kept["requests"]), "usd": float(kept["usd"])}
        except FileNotFoundError:
            kept = {"day": ""}
        except (ValueError, KeyError, TypeError):
            # Guessing zero would switch the brake off.
            raise SystemExit("STOP: %s cannot be read. Look at it, then delete it." % self.path)
        return kept if kept["day"] == day else {"day": day, "requests": 0, "usd": 0.0}

    def _keep(self, entry):
        new = self.path.with_suffix(".new")
        new.write_text(json.dumps(entry))
        new.replace(self.path)

    def reserve(self):
        """Counts a request before it is sent, so that a crash cannot hide one."""
        entry = self._today()
        if entry["requests"] >= self.daily:
            raise DesignError(429, "daily_limit")
        entry["requests"] += 1
        self._keep(entry)

    def pay(self, usd):
        entry = self._today()
        entry["usd"] = round(entry["usd"] + usd, 6)
        self._keep(entry)
        return entry


class ApiDesigner:
    def __init__(self, key, level, limit, ledger, url=API):
        self.level, self.limit, self.ledger = level, limit, ledger
        self._key, self._url = key, urllib.parse.urlsplit(url)

    def design(self, png, gone):
        body = json.dumps({
            "model": MODEL,
            "system_instruction": PROMPT.read_text(encoding="utf-8"),
            "input": [{"type": "text", "text": ASK}, {"type": "image", "data": base64.b64encode(png).decode(), "mime_type": "image/png"}],
            "generation_config": {"thinking_level": self.level, "max_output_tokens": MOST_TOKENS},
            "response_format": {"type": "text", "mime_type": "application/json"},
            "store": False,
        })
        self.ledger.reserve()
        return self._read(*self._send(body, gone))

    def _send(self, body, gone):
        """Sends once and never again. The request runs beside this loop, which watches the clock and the app."""
        # The loop below ends the wait. The socket gives up a little later, in case nobody hung up.
        if self._url.scheme == "https":
            connection = http.client.HTTPSConnection(self._url.hostname, self._url.port, timeout=self.limit + 5, context=trusted())
        else:
            connection = http.client.HTTPConnection(self._url.hostname, self._url.port, timeout=self.limit + 5)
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
        end = time.monotonic() + self.limit
        try:
            while asking.is_alive():
                asking.join(0.1)
                if asking.is_alive() and gone():
                    raise Cancelled()
                if asking.is_alive() and time.monotonic() > end:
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

    def _read(self, status, data):
        if status == 429:
            raise DesignError(429, "no_quota")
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
        usd = (fresh * PRICE_IN + cached * PRICE_CACHED + out * PRICE_OUT) / 1e6
        day = self.ledger.pay(usd)
        print("tokens: %d in (%d cached), %d out, %d thinking, about $%.4f. Today: %d of %d requests, about $%.4f"
              % (*tokens, usd, day["requests"], self.ledger.daily, day["usd"]), flush=True)
        if state == "incomplete":
            raise DesignError(502, "cut_off")
        if state != "completed":
            raise DesignError(502, "upstream_failed")
        if "{" not in text:
            raise DesignError(422, "refused")
        return text, {}
