#!/usr/bin/env python3
"""Offline measurement harness for IW-65 Point 6 (bridge visual self-critique).

Measures render time, contact-sheet byte size, prompt + JSON token overhead, and projected USD cost
across all stored fixtures using zero live API calls.
"""
import json
import math
import time
from pathlib import Path

from api_designer import MODELS
from designer import PROMPT
from preview_render import render_contact_sheet
from refine import DEFAULT_TILE, REFINE_PROMPT

ROOT = Path(__file__).resolve().parents[2]
AI_FIXTURES = ROOT / "pico/app/src/test/resources/ai"
# Gemini multimodal tile budget: 258 tokens per 320px-class image tile (drawing + 3 rendered views = 4 tiles).
TOKENS_PER_IMAGE_TILE = 258


def approx_tokens(text):
    return int(math.ceil(len(text.encode("utf-8")) / 3.8))


def measure_all(tile=DEFAULT_TILE, save_dir=None):
    sys_tokens = approx_tokens(PROMPT.read_text(encoding="utf-8"))
    critique_tokens = approx_tokens(REFINE_PROMPT.read_text(encoding="utf-8"))
    rows = []
    for path in sorted(AI_FIXTURES.glob("answer-*.json")):
        raw = path.read_text(encoding="utf-8")
        design = json.loads(raw)
        if not (design.get("parts") or design.get("details")):
            continue
        t0 = time.monotonic()
        sheet = render_contact_sheet(design, tile=tile)
        render_ms = (time.monotonic() - t0) * 1000.0
        if save_dir is not None:
            out = Path(save_dir) / (path.stem.replace("answer-", "") + "_3view.png")
            out.parent.mkdir(parents=True, exist_ok=True)
            out.write_bytes(sheet)
        json_tokens = approx_tokens(raw)
        # Refinement input: cached system prompt + critique text + original drawing (1 tile) + 3-view sheet (3 tiles) + first JSON.
        refine_fresh_in = critique_tokens + json_tokens + TOKENS_PER_IMAGE_TILE * 4
        refine_cached_in = sys_tokens
        # Projected output + thinking tokens for a targeted correction (~1.0x first JSON output + ~1200 thinking).
        proj_out_tokens = json_tokens + 1200
        costs = {}
        for model, p_in, p_cached, p_out in MODELS:
            usd = (refine_fresh_in * p_in + refine_cached_in * p_cached + proj_out_tokens * p_out) / 1e6
            costs[model] = round(usd, 5)
        rows.append({
            "fixture": path.stem.replace("answer-", ""),
            "render_ms": round(render_ms, 1),
            "sheet_bytes": len(sheet),
            "json_tokens": json_tokens,
            "refine_in_tokens": refine_fresh_in + refine_cached_in,
            "proj_out_tokens": proj_out_tokens,
            "proj_usd": costs,
        })
    return rows


if __name__ == "__main__":
    import sys

    out_dir = sys.argv[1] if len(sys.argv) > 1 else None
    rows = measure_all(save_dir=out_dir)
    for r in rows:
        print(
            "%-8s render=%6.1f ms  sheet=%5.1f KB  in=%5d tok  proj_out=%4d tok  helium=$%.4f  flash=$%.4f"
            % (
                r["fixture"],
                r["render_ms"],
                r["sheet_bytes"] / 1024.0,
                r["refine_in_tokens"],
                r["proj_out_tokens"],
                r["proj_usd"]["gemini-helium"],
                r["proj_usd"]["gemini-3.8-flash"],
            )
        )
    avg_ms = sum(r["render_ms"] for r in rows) / max(1, len(rows))
    avg_kb = sum(r["sheet_bytes"] for r in rows) / max(1, len(rows)) / 1024.0
    avg_in = sum(r["refine_in_tokens"] for r in rows) / max(1, len(rows))
    avg_h = sum(r["proj_usd"]["gemini-helium"] for r in rows) / max(1, len(rows))
    avg_f = sum(r["proj_usd"]["gemini-3.8-flash"] for r in rows) / max(1, len(rows))
    print(
        "AVERAGE  render=%6.1f ms  sheet=%5.1f KB  in=%5.0f tok  helium=$%.4f  flash=$%.4f"
        % (avg_ms, avg_kb, avg_in, avg_h, avg_f)
    )
