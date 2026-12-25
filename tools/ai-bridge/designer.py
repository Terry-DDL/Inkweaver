"""Turns one picture into a design. The HTTP side is in bridge.py and the wording is in prompt.md."""
import json
import os
import shutil
import signal
import subprocess
import tempfile
import time
from pathlib import Path

PROMPT = Path(__file__).with_name("prompt.md")
ASK = "Open the picture %s and answer with the JSON object."
# The drawing is untrusted, so the agent gets our prompt instead of the default one and may only read files.
AGENT = """---
name: inkweaver-designer
description: Answers a rough drawing with one Inkweaver design.
tools:
  - read_file
excludeDefaultComponents: true
mainAgent: true
subagent: false
commandExecutionPolicy: off
---
# System Prompt

"""


class DesignError(Exception):
    """`status` is the HTTP status and `code` the word the app receives. Neither holds any upstream text."""

    def __init__(self, status, code):
        super().__init__(code)
        self.status, self.code = status, code


class Cancelled(Exception):
    """The app hung up."""


class FakeDesigner:
    """Answers with a fixture after a delay. Uses no quota."""

    def __init__(self, fixture, delay):
        self.text, self.delay = Path(fixture).read_text(encoding="utf-8"), delay

    def design(self, png, gone):
        end = time.monotonic() + self.delay
        while time.monotonic() < end:
            if gone():
                raise Cancelled()
            time.sleep(0.05)
        return self.text, {}

    def refine(self, drawing_png, first_json, preview_png, gone):
        return self.design(drawing_png, gone)


class CliDesigner:
    """One headless run of the signed-in Antigravity CLI for each picture, in an empty folder of its own."""

    def __init__(self, model, limit, command=None):
        self.command = command or shutil.which("agy") or os.path.expanduser("~/.local/bin/agy")
        if not os.access(self.command, os.X_OK):
            raise SystemExit("STOP: the Antigravity CLI (agy) was not found.")
        self.model, self.limit = model, limit

    def design(self, png, gone):
        with tempfile.TemporaryDirectory(prefix="inkweaver-") as folder:
            agent = Path(folder, ".agents", "agents", "inkweaver-designer.md")
            agent.parent.mkdir(parents=True)
            agent.write_text(AGENT + PROMPT.read_text(encoding="utf-8"), encoding="utf-8")
            Path(folder, "drawing.png").write_bytes(png)
            return self._read(*self._run(os.path.realpath(folder), gone))

    def _run(self, folder, gone):
        # read_file takes only absolute paths.
        args = [self.command, "-p", ASK % os.path.join(folder, "drawing.png"), "--agent", "inkweaver-designer", "--model", self.model,
                "--mode", "plan", "--output-format", "json"]
        # Its own process group, so that helpers of the CLI stop with it.
        run = subprocess.Popen(args, cwd=folder, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                               stderr=subprocess.PIPE, start_new_session=True)
        end = time.monotonic() + self.limit
        try:
            while True:
                try:
                    out, _ = run.communicate(timeout=0.25)
                    return run.returncode, out.decode("utf-8", "replace")
                except subprocess.TimeoutExpired:
                    if gone():
                        raise Cancelled()
                    if time.monotonic() > end:
                        raise DesignError(504, "too_slow")
        finally:
            if run.poll() is None:
                os.killpg(run.pid, signal.SIGKILL)
                run.communicate()

    @staticmethod
    def _read(code, out):
        """The CLI's own messages may name the account, so they are never passed on."""
        try:
            envelope = json.loads(out[out.index("{"):])
        except ValueError:
            raise DesignError(502, "upstream_failed")
        text = envelope.get("response") or ""
        if code or envelope.get("status") != "SUCCESS" or not text:
            raise DesignError(502, "upstream_failed")
        if "{" not in text:
            raise DesignError(422, "refused")
        return text, envelope.get("usage") or {}
