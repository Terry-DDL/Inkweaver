# AI designer

`dev.inkweaver.app.ai` turns a drawing into a `FormDesign` with the help of an AI. The app sends a picture to a small service and never holds a key, a prompt or a model name:

    app -> design service -> AI

During development the service is `tools/ai-bridge`, which runs on your own computer and uses your signed-in Antigravity CLI. A hosted service can replace it behind the same contract. The design format is in [form-design.md](form-design.md).

## Use it from the stage

```kotlin
// Once, for as long as the stage lives. It remembers the latest eight designs.
val designer = AiDesigner.of(context)

// On Enter: show the inflated drawing at once, then ask. `strokes` are those given to FormEngine.inflate.
when (val result = designer.design(strokes)) {
    is AiResult.Designed -> // build with FormEngine and PaintedWorld, then change over
    is AiResult.Unavailable -> // keep the inflated drawing; result.reason says why
}
```

- `design` suspends, does its work off the main thread and may be called from any thread. It returns within 60 seconds.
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
| 502 and others | The AI or the service failed, or the request was wrong | `OFFLINE` |

An error body is `{"error": "one_word"}`. When the app closes the connection, the service stops the work. `GET /health` answers `{"status": "ok", "busy": false}`.

## Run the bridge

Python 3 and the standard library are enough. From the repository root:

```bash
python3 tools/ai-bridge/bridge.py --fake
```

This answers with a fixture after 3 seconds and uses no quota. `--delay` and `--fixture` change that. Leave out `--fake` to use your own Antigravity CLI, which must be signed in already. Then let the emulator or headset reach your computer:

```bash
adb reverse tcp:8787 tcp:8787
```

Repeat that after every restart of the device. Only debug builds have the address, the internet permission and the exception for plain text, and the exception covers only `127.0.0.1`. A release build has no address and always answers `OFFLINE`.

- `--model` chooses another model from `agy models`. `--limit` is the time limit in seconds and must stay below the 60 seconds of the app.
- `--keep FOLDER` is a debug switch that keeps every drawing and answer. Without it nothing is kept by the bridge. The Antigravity CLI has its own history on the computer.
- The bridge listens on this computer only, refuses other host names and web forms, and works on one drawing at a time. It prints the result, the seconds and the token counts, never upstream text.
- The AI runs as a restricted agent in an empty temporary folder. Its only tool is reading files.
- `python3 tools/ai-bridge/check_bridge.py` tests all of this without the AI.

`prompt.md` holds the whole prompt. It is read for every drawing, so an edit works at once. Judge a change by several drawings, because sample values in it are easily copied into every world.

## Speed

Measured on 2026-12-22 with `gemini-helium-medium`: 13 to 29 seconds for eleven answers, most of them 19 to 21. The first test took 46 seconds with the same model.

- Writing the answer costs the most: 1,800 to 5,900 tokens, thinking included. The first test wrote about 9,000.
- The prompt asks for a quick decision, 8 to 18 parts and two decimals. That took thinking from 5,700 tokens to about 1,000. One cat still thought for 3,400 tokens and needed 29 seconds.
- Replacing the CLI's own instructions with ours cut the input from 24,000 to 10,000 tokens.
- The CLI cannot take a picture with the question, so the AI opens it as a file, which costs an extra step. A hosted service can send both together.
- `gemini-helium-low` needs 15 to 16 seconds, but its shapes are plainer.
