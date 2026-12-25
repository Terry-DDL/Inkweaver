"""One-pass visual self-critique wrapper for Inkweaver designs (IW-65 Point 6).

Draws the AI's first answer offline from front, side, and three-quarters, then sends the rendered
views back alongside the original drawing once so the model can correct the five worst defects.
"""
import json
import time
from pathlib import Path

from designer import Cancelled, DesignError
from preview_render import render_contact_sheet

REFINE_PROMPT = Path(__file__).with_name("refine_prompt.md")
DEFAULT_TILE = 280


def extract_json_object(text):
    """Extracts the first valid JSON object from an answer string, or None."""
    start = text.find("{")
    if start < 0:
        return None
    try:
        obj, _ = json.JSONDecoder().raw_decode(text, start)
        return obj if isinstance(obj, dict) else None
    except ValueError:
        return None


def has_sculptable_geometry(design):
    if not isinstance(design, dict):
        return False
    return bool(design.get("parts") or design.get("details"))


class RefiningDesigner:
    """Wraps a base designer with an offline 3-view render and a single visual self-critique pass."""

    def __init__(self, base, tile=DEFAULT_TILE):
        self.base = base
        self.tile = int(tile)

    def design(self, png, gone):
        first_text, first_info = self.base.design(png, gone)
        parsed = extract_json_object(first_text)
        if not has_sculptable_geometry(parsed) or not hasattr(self.base, "refine"):
            return first_text, first_info
        t0 = time.monotonic()
        preview_png = render_contact_sheet(parsed, tile=self.tile)
        render_ms = round((time.monotonic() - t0) * 1000.0, 1)
        if gone():
            raise Cancelled()
        try:
            refined_text, refine_info = self.base.refine(png, first_text, preview_png, gone)
        except DesignError as e:
            # Keep the valid first answer when the refinement pass fails or runs out of time/budget.
            usage = {
                "first": first_info,
                "render_ms": render_ms,
                "preview_bytes": len(preview_png),
                "refine_skipped": e.code,
            }
            return first_text, usage
        usage = {
            "first": first_info,
            "render_ms": render_ms,
            "preview_bytes": len(preview_png),
            "refine": refine_info,
            "total_usd": round(float(first_info.get("usd", 0.0)) + float(refine_info.get("usd", 0.0)), 6),
        }
        return refined_text, usage

    def refine(self, png, first_text, preview_png, gone):
        return self.base.refine(png, first_text, preview_png, gone)
