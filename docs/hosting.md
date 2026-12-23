# Hosting the AI design service

The same `tools/ai-bridge/bridge.py` runs locally or in a container with `--hosted`. Nothing is deployed by this repository.

## Build and start

Build from the repository root (contains no secrets or drawings):

```bash
docker build -f tools/ai-bridge/Dockerfile -t inkweaver-ai-bridge .
docker run --rm -p 8080:8080 \
  -e GEMINI_API_KEY="YOUR_KEY" \
  -e DAILY_LIMIT=40 \
  -e TOTAL_USD_LIMIT=10 \
  -e MAX_PER_MINUTE=6 \
  -e MAX_CONCURRENT=4 \
  -v inkweaver-ledger:/data \
  inkweaver-ai-bridge
```

`GET /health` costs nothing and returns `{"status": "ok", "busy": false}` (plus `"paused": true` when paused). `POST /design` keeps the exact contract in [ai-designer.md](ai-designer.md).

## Settings

| Variable | Default (`--hosted`) | Meaning |
|---|---|---|
| `GEMINI_API_KEY` | required | Read from env only; macOS keychain is never used in hosted mode. |
| `PORT` | `8080` (container) / `--port` | Listening port on `0.0.0.0`. |
| `THINKING_LEVEL` | `low` | `minimal`, `low`, `medium`, or `high` (`minimal` clamps to `low` for `gemini-3.8-flash`). |
| `REQUEST_LIMIT` | `55` | Total seconds allowed per `/design` call across primary and fallback model. |
| `MAX_CONCURRENT` | `4` | Active requests allowed at once; extras receive `503 {"error":"busy"}` immediately (no queue). |
| `MAX_PER_MINUTE` | `6` | Requests per caller IP per 60 s (salted hash in memory only); extras receive `429 {"error":"rate_limit"}`. |
| `DAILY_LIMIT` | `40` | Maximum reserved requests per UTC/host day; extras receive `429 {"error":"daily_limit"}`. |
| `TOTAL_USD_LIMIT` | `10.0` | Cumulative spend cap across days; once reached, extras receive `429 {"error":"budget_limit"}`. |
| `LEDGER_PATH` | `/data/gemini-usage.json` | Writable path for persistent usage counts. |
| `SERVICE_PAUSED` | `0` | Set to `1`/`true` to return `503 {"error":"paused"}` for all `/design` calls while `/health` stays `200`. |

## Storage

One JSON file under 1 KB (`LEDGER_PATH`) updated atomically via `<file>.new` rename. It stores only `day`, `requests`, `usd`, and `total_usd`. Mount a persistent volume at `/data` (or configure an equivalent persistent file) so limits survive container restarts. Without persistent storage, a restart resets counts to zero.

## Stop everything at once

- Soft stop (keeps `/health` up): set `SERVICE_PAUSED=1` and restart/redeploy.
- Hard stop: scale instances to `0` or stop the container.
- The app treats `429`/`503` as `OFFLINE` and keeps the person's own world.

## Maximum cost

- Worst case per request on `gemini-helium` (10,000 output tokens at $7.50/M + ~5,200 input tokens at $1.50/M) is about **$0.083**.
- At measured `low` thinking (~$0.025/request), `DAILY_LIMIT=40` is about **$1.00/day** (worst case ~$3.30/day).
- `TOTAL_USD_LIMIT` stops further requests once cumulative estimated spend reaches the cap (a request already in flight may finish slightly over it, by at most one request per concurrent slot).

## Privacy

- `--keep` is rejected in hosted mode; no drawing or answer is written to disk.
- Logs record only result word, model name, elapsed seconds, tokens, estimated cost, and HTTP refusal code — never upstream text, keys, drawings, or caller IP addresses.
- Per-caller rate limiting keeps only a salted SHA-256 hash in memory and drops entries after 60 seconds.
