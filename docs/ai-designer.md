# AI designer

`dev.inkweaver.app.ai` turns a drawing into a `FormDesign` with the help of an AI. The app sends a picture to a small service and never holds a key, a prompt or a model name:

    app -> design service -> AI

During development the service is `tools/ai-bridge`, which runs on your own computer and uses either the Gemini API with your key or your signed-in Antigravity CLI. A hosted service can replace it behind the same contract. The design format is in [form-design.md](form-design.md).

## On the stage

Enter shows the person's own drawing at once and asks at the same moment. When the answer is there, its world is built and uploaded out of view. While the first world is still in ink it changes there; once that stands in all its colours, it changes in colour.

| Part | Job |
|---|---|
| `EntryScenes` | Keeps the one `AiDesigner` and builds both worlds from the seed of the drawing. A known answer is built directly, without the first world. |
| `AiCompletion` | One answer on its way: asking, preparing, waiting, uploading, changing. It also brings the stand-in of `LocalDesign`. A fault is logged once; if nothing can be built, the person's own world stays. |
| `EnterWorldTimeline` | The change: from ink, 1.6 s of handover and 3 s of bloom. A world in colour changes into another in 3 s and keeps its colours. |
| `WorldSceneController` | Holds the standing `MountedWorld` and for a short time the next one. |
| `InkHandover`, `SurfacePictures` | What each layer, the sky and the ground do during the handover. |
| `InkDrops`, `Inscription` | The quiet sign while the AI works, and the name when the new world stands. |

The log tag `InkweaverFreeInk` shows `ai_answered`, `ai_change_start` and `bloom_complete`, or `ai_unavailable` with its reason.

`AiDesigner` itself has two calls, `design(strokes)` and `remembered(strokes)`. The strokes are those given to `FormEngine.inflate`.

- `design` suspends, does its work off the main thread and may be called from any thread. It returns within 120 seconds. After 25 seconds of waiting the being of `LocalDesign` comes on stage meanwhile, and an answer that still arrives takes its place in colour, where it stands, at a quiet moment (at most 10 s later). When it gives no design, `LocalDesign` makes a being from the strokes on the device (also for a world with no body in it), and the change happens as for an answer.
- It throws only `CancellationException`. Cancel it on Return, on Reset and when the drawing changes. That closes the connection, and the service stops the AI.
- Use the same seed for the design as for the inflated drawing, so that the same drawing gives the same world.
- Enter, Return, Enter with an unchanged drawing answers from memory. Failures are not remembered, so the next Enter tries again.
- `name` and `story` are untrusted display text. Show them as plain text only.

| Reason | Meaning |
|---|---|
| `EMPTY` | Nothing usable is drawn |
| `OFFLINE` | No service address in this build, no connection, or the service failed |
| `TOO_SLOW` | No answer within the limit |
| `REFUSED` | The AI answered without a design |
| `UNUSABLE` | The design is broken, larger than 256 KB or has nothing to build |

A request is repeated once, after a second, and only when it never reached the AI: the connection failed or the service was busy. Nothing is asked twice after a timeout or a bad design, because that would cost a second design and double the wait.

## The picture

768 x 640 pixels, black lines on white, PNG. It is a window on the plane z = 0 in the metres of the form engine: x from -2.4 to 2.4, y from -0.2 to 3.8, 160 pixels to the metre. `PictureFrame` takes the framing from the form engine itself. The prompt names the same window, and a test fails when the two differ.

## The contract

`POST /design` with `Content-Type: image/png`, a `Content-Length` of at most 512 KB and the PNG as the body.

| Status | Meaning | In the app |
|---|---|---|
| 200 | The body is the design. Text around the JSON object is allowed. | `DesignParser` decides |
| 422 | The AI answered without a design | `REFUSED` |
| 503 | Busy with another drawing | asks once more, then `OFFLINE` |
| 504 | The AI took too long | `TOO_SLOW` |
| 429 | The daily limit of the bridge or the quota of the AI is used up | `OFFLINE` |
| 502 and others | The AI or the service failed, or the request was wrong | `OFFLINE` |

An error body is `{"error": "one_word"}`. When the app closes the connection, the service stops the work. `GET /health` answers `{"status": "ok", "busy": false}`.

## Run the bridge

Python 3 and the standard library are enough. From the repository root:

```bash
python3 tools/ai-bridge/bridge.py --fake
```

This answers with a fixture after 3 seconds and uses no quota. `--delay` and `--fixture` change that; more answers are in `pico/app/src/test/resources/ai`. Use `--api` instead for the Gemini API, see below, or neither for your own Antigravity CLI, which must be signed in already. Then let the emulator or headset reach your computer:

```bash
adb reverse tcp:8787 tcp:8787
```

Repeat that after every restart of the device. Only debug builds have this address and the exception for plain text, and the exception covers only `127.0.0.1`. A release build asks the `https` address given at build time, or nobody ([release.md](release.md)).

- `--model` chooses another model of the CLI from `agy models`. `--limit` is the time limit in seconds and is 115 by default, just below the 120 seconds that the app waits.
- `--keep FOLDER` is a debug switch that keeps every drawing and answer. Without it nothing is kept by the bridge. The Antigravity CLI has its own history on the computer.
- The bridge listens on this computer only, refuses other host names and web forms, and works on one drawing at a time. It prints the result, the seconds and the token counts, never upstream text.
- The CLI runs as a restricted agent in an empty temporary folder. Its only tool is reading files.
- `python3 tools/ai-bridge/check_bridge.py` tests all of this without the AI.

### With the Gemini API

Every answer costs money. Store the key once in the macOS keychain. The command asks for it and shows nothing:

```bash
security add-generic-password -a "$USER" -s inkweaver-gemini -w
```

```bash
python3 tools/ai-bridge/bridge.py --api
```

- Outside a Mac the bridge takes the key from the environment variable `GEMINI_API_KEY`. That variable also wins on a Mac. The key is in no file, command line, log or error.
- `--thinking` is `minimal`, `low`, `medium` or `high`; `medium` is the default. The primary model is `gemini-helium`, falling back once to `gemini-3.8-flash` on `429`/`503`.
- `--daily` is the most requests in one day, 40 unless you change it. They are counted before they are sent, in `~/.inkweaver/gemini-usage.json`. If that file is damaged the bridge does not start.
- Nothing is sent twice. An answer has at most 10,000 tokens, thinking included, which is about 0.08 US dollars.
- After each answer the bridge prints its tokens and the estimated price of it and of the day. The prices are in `api_designer.py` with their source and date. A request that was cancelled or timed out is counted, but its price is unknown and not in the sum; Google may still charge it.
- Google is asked not to store the request.

`prompt.md` holds the whole prompt. It is read for every drawing, so an edit works at once. Judge a change by several drawings, because sample values in it are easily copied into every world.

## Speed

Measured on 2026-12-23 with the Gemini API (`gemini-helium`) on the six test drawings: `medium` averaged **13.8 s** (7.6–17.0 s) and **$0.035** per answer ($10 ≈ 285 answers); `low` averaged **9.5 s** (6.5–11.9 s) and **$0.025** per answer. `medium` is the default from 2026-12-23.

Earlier CLI measurements on 2026-12-22 with `gemini-helium-medium`: 13 to 29 seconds for eleven answers, most of them 19 to 21. The first test took 46 seconds with the same model.

- Writing the answer costs the most: 1,800 to 5,900 tokens, thinking included. The first test wrote about 9,000.
- The prompt asks for a quick decision, 8 to 18 parts and two decimals. That took thinking from 5,700 tokens to about 1,000. One cat still thought for 3,400 tokens and needed 29 seconds.
- Replacing the CLI's own instructions with ours cut the input from 24,000 to 10,000 tokens.
- The CLI cannot take a picture with the question, so the AI opens it as a file, which costs an extra step. A hosted service can send both together.
- `gemini-helium-low` needs 15 to 16 seconds, but its shapes are plainer.
