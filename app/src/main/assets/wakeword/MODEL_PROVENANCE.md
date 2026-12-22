# openWakeWord LiteRT Model Assets & Provenance

## Bundled Pretrained Models (Apache 2.0)

All three required offline models are bundled directly in `app/src/main/assets/wakeword/` and run locally via LiteRT (`com.google.ai.edge.litert:litert:1.4.2`). No API keys, cloud services, or custom training are required.

| File | Bytes | SHA-256 | Source | License | Role |
| :--- | ---: | :--- | :--- | :--- | :--- |
| `melspectrogram.tflite` | 1,092,516 | `96fa0adccb6e8cf95cb14465409a1a2898ee4a96a85bb9ed3c7eb0e68bf163e8` | `https://github.com/dscripka/openWakeWord/releases/download/v0.5.1/melspectrogram.tflite` | Apache 2.0 | Converts 16 kHz mono int16-range float PCM (1280 new + 480 overlap = 1760 samples) to 8×32 mel frames, normalized via `x / 10 + 2` |
| `embedding_model.tflite` | 1,330,312 | `c0aea21eb84a4ce90a08c870da41b7a7173b45269e6a3207c71d67c40f3a59d8` | `https://github.com/dscripka/openWakeWord/releases/download/v0.5.1/embedding_model.tflite` | Apache 2.0 | Google frozen speech embedding backbone; converts `[1, 76, 32, 1]` mel window to a 96-dim float speech embedding |
| `hey_jarvis.tflite` | 1,278,912 | `14bff778604985e1b5c19f0f7bbe477a69cf281d8db34b232b3b972411f710e2` | `https://github.com/dscripka/openWakeWord/releases/download/v0.5.1/hey_jarvis_v0.1.tflite` | Apache 2.0 | Official pretrained **"Hey Jarvis"** wake-word classifier (`[1, 16, 96] FLOAT32 -> [1, 1] FLOAT32` sigmoid probability) |

## Optional Custom Keyword Model Contract

Users may optionally enter a custom wake word in Settings and import a compatible `.tflite` classifier via Android's document picker (stored in app-internal `filesDir/wakeword/<slug>.tflite`). `WakeWordModelStore` strictly enforces:

- File size: `1 KB <= size <= 20 MB`, magic bytes `TFL3` at offset `4..7`.
- Input tensor: `FLOAT32`, shape `[1, N, 96]` (typically `[1, 16, 96]`) or flattened `[1, 96*N]` (`1 <= N <= 64`).
- Output tensor: `FLOAT32`, single scalar element (`[1, 1]` or `[1]`).
- Dry-run LiteRT smoke test: finite sigmoid confidence score in `[0.0, 1.0]`.

The app never fabricates models or falls back to heuristic DSP thresholds if an unbundled custom keyword is selected.
