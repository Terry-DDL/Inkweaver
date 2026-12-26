# Hosting the AI design service

The same `tools/ai-bridge/bridge.py` runs locally or in a container with `--hosted`. Nothing is deployed by this repository.

## Build and start

Build from the repository root (contains no secrets or drawings):

```bash
docker build -f tools/ai-bridge/Dockerfile -t inkweaver-ai-bridge .
docker run --rm -p 8080:8080 \
  -e GEMINI_API_KEY="YOUR_KEY" \
  -e CLIENT_IP_HEADER="Fly-Client-IP" \
  -e DAILY_LIMIT=40 \
  -e TOTAL_USD_LIMIT=10 \
  -e MAX_PER_MINUTE=4 \
  -e MAX_PER_DAY_PER_CALLER=12 \
  -e MAX_CONCURRENT=4 \
  -v inkweaver-ledger:/data \
  inkweaver-ai-bridge
```

`GET /health` costs nothing and returns `{"status": "ok", "busy": false}` (plus `"paused": true` when paused). `POST /design` keeps the exact contract in [ai-designer.md](ai-designer.md). A hosted service has no `/refine`.

## Settings

| Variable | Default (`--hosted`) | Meaning |
|---|---|---|
| `GEMINI_API_KEY` | required | Read from env only; macOS keychain is never used in hosted mode. |
| `PORT` | `8080` (container) / `--port` | Listening port on `0.0.0.0`. |
| `CLIENT_IP_HEADER` | `""` (empty) | Host-set proxy header (e.g. `Fly-Client-IP`). When empty, uses the TCP peer address and ignores `X-Forwarded-For`. |
| `THINKING_LEVEL` | `medium` | `minimal`, `low`, `medium`, or `high` (`minimal` clamps to `low` for `gemini-3.8-flash`). |
| `REQUEST_LIMIT` | `115` | Total seconds allowed per `/design` call across primary and fallback model. |
| `MAX_CONCURRENT` | `4` | Active requests allowed at once; extras receive `503 {"error":"busy"}` immediately (no queue). |
| `MAX_PER_MINUTE` | `4` | Requests per caller per 60 s; extras receive `429 {"error":"rate_limit"}`. |
| `MAX_PER_DAY_PER_CALLER` | `12` | Requests per caller per calendar day; extras receive `429 {"error":"caller_daily_limit"}`. |
| `MAX_CALLER_ENTRIES` | `10000` | Upper bound on tracked caller hashes in memory. |
| `DAILY_LIMIT` | `40` | Maximum reserved requests per UTC/host day; extras receive `429 {"error":"daily_limit"}`. |
| `TOTAL_USD_LIMIT` | `10.0` | Cumulative spend cap across days; extras receive `429 {"error":"budget_limit"}`. |
| `LEDGER_PATH` | `/data/gemini-usage.json` | Writable path for persistent usage counts. |
| `SERVICE_PAUSED` | `0` | Set to `1`/`true` to return `503 {"error":"paused"}` for all `/design` calls while `/health` stays `200`. |

## What a stranger can do with the address

The address is readable from the APK, and no secret in the APK would change that. So assume anyone can call it.

| Attempt | What stops it |
|---|---|
| Spend the budget | Per-caller minute and day limits (one IPv4 address, or one IPv6 `/64`), `DAILY_LIMIT`, `TOTAL_USD_LIMIT`. |
| Send junk that is paid for and yields nothing | Only a complete 8-bit PNG of at most 1024 by 1024 pixels is sent upstream. |
| Use it as a free text model | No `/refine`; the only input is a picture, and the instructions are fixed. |
| Tie up the service | `MAX_CONCURRENT` designs, 32 open connections, 30 seconds to send a whole request. |

**Still open without accounts:** someone with several addresses can use up the day's requests, so that others get the being made on the device (four addresses are enough with the defaults). Anyone can send their own picture and read the answer. Many addresses can occupy all 32 connections; a proxy or host firewall is the place to stop that. Set a spend limit at the model provider too, which is an account setting for the owner.

## Storage

One JSON file under 1 KB (`LEDGER_PATH`) updated atomically via `<file>.new` rename. It stores only `day`, `requests`, `usd`, and `total_usd`. Mount a persistent volume writable by the non-root `app` user at `/data` (if it is not writable, the service stops immediately at startup with an error). Without persistent storage, a restart resets counts to zero.

## Stop everything at once

- Soft stop (keeps `/health` up): set `SERVICE_PAUSED=1` and restart/redeploy.
- Hard stop: scale instances to `0` or stop the container.

## What the app does on refusal

From `BridgeClient.kt` and `AiDesigner.kt`:
- `503` (`busy` or `paused`): mapped to `BridgeReply.NotReached`. The app **waits 1 second and asks once more**; if the second attempt also fails, it treats the AI as `OFFLINE` and keeps the person's own world.
- `429` (`rate_limit`, `caller_daily_limit`, `daily_limit`, `budget_limit`): mapped to `OFFLINE` immediately with **no second try**, keeping the person's own world.
- `504`: `TOO_SLOW` (no retry). `422`: `REFUSED` (no retry).

## Maximum cost

- Each request reserves its worst-case price before sending (`EST_MAX_INPUT_TOKENS=6000` + `MOST_TOKENS=20000`, about **$0.159** on `gemini-helium`), and replaces it with the measured price when the answer arrives.
- Only HTTP `429` and `503` refund the request count and reserved price. Timeouts, cancellations, crashes, and broken responses keep their reserved worst-case price so the balance cannot be drained below `TOTAL_USD_LIMIT`.
- At measured `medium` thinking (~$0.035 and ~14 s average per answer, slowest 17 s): `$10` buys about **285 answers** (~119 worst case at ~$0.084); `$20` buys about **570 answers** (~238 worst case).

## Privacy

- `--keep` is rejected in hosted mode; no drawing or answer is written to disk.
- Logs record only result word, model name, elapsed seconds, tokens, estimated cost, and HTTP refusal code — never upstream text, keys, drawings, or caller IP addresses.
- Per-caller rate and daily limits keep only salted SHA-256 hashes in memory (capped at `MAX_CALLER_ENTRIES`). Minute entries expire after 60 s; daily entries are dropped when the calendar day changes.
