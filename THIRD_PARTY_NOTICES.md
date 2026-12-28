# Third-party notices

The MIT license in [LICENSE](LICENSE) covers the original Yohaku YOHAKU source
code in this repository. It does **not** cover the third-party components
listed below; those remain under their own licenses.

## Included build dependencies

| Component | Version / source | License | Local license file |
| --- | --- | --- | --- |
| libXray (XTLS) | <https://github.com/XTLS/libXray> | MIT | `android/third_party/libxray/android/libxray-android/LICENSE` |
| Xray-core | <https://github.com/XTLS/Xray-core> | MPL-2.0 | `android/third_party/xray/arm64/LICENSE`, `android/third_party/libxray/android/libxray-android/LICENSE-Xray-core` |
| sherpa-onnx | <https://github.com/k2-fsa/sherpa-onnx> | Apache-2.0 | `android/third_party/sherpa-onnx/LICENSE-sherpa-onnx.txt` |
| Matcha-TTS (via sherpa-onnx) | <https://github.com/shivammehta25/Matcha-TTS> | see notice | `android/third_party/sherpa-onnx/NOTICE-matcha-tts.txt` |
| MeloTTS (via sherpa-onnx) | <https://github.com/myshell-ai/MeloTTS> | see notice | `android/third_party/sherpa-onnx/LICENSE-melo-tts.txt` |
| Java-WebSocket | 1.6.0, <https://github.com/TooTallNate/Java-WebSocket> | MIT | `android/third_party/edge-tts/LICENSE-Java-WebSocket` |
| SLF4J API | 2.0.16, <https://www.slf4j.org/> | MIT | `android/third_party/edge-tts/LICENSE-slf4j` |
| Kotlin standard library | bundled by sherpa-onnx | Apache-2.0 | `android/third_party/sherpa-onnx/LICENSE-kotlin-stdlib`, `NOTICE-kotlin-stdlib.txt` |

`libgojni.so` is a gomobile build that includes Xray-core and its Go module
dependencies. The primary upstream projects and their license texts are listed
above. If you redistribute a compiled application, you are responsible for
complying with all applicable third-party licenses (including MPL-2.0 source
availability requirements for Xray-core).

## Not included in this repository

- **Character art, videos, game UI captures and other game-specific media**
  under the original `android/assets/` tree are not included. Their copyright
  holders retain all rights. The project is not affiliated with miHoYo /
  HoYoverse.
- **Live2D / ASR / TTS model files** are not included. They have their own
  licenses (for example, the bundled whale-girl model declared
  CC BY-NC-SA 4.0 and specific attribution requirements in the full project).
- **Live2D Cubism runtime / vendor bundles** under `android/assets/ai/vendor`
  are not included. Check the Live2D Cubism SDK license before redistributing.
- **APK builds and signing keys** are not included.

The original HTML/JS source for the ZZZ WebView page and the AI assistant page
(`android/assets/zzz/index.html`, `android/assets/ai/*.js` and its HTML) is
included as source code. It still requires the excluded media, models and
runtime files to work at runtime.
