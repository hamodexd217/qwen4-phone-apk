# Android app

The Android app now embeds the native llama.cpp inference library from the upstream v1.1.1 Android binding.

## Current implementation

- Kotlin + Jetpack Compose Android interface.
- Native ARM64 llama.cpp engine through the upstream Android JNI binding.
- GitHub Actions checks out `ggml-org/llama.cpp` at tag `v1.1.1` and builds it with Android NDK/CMake.
- GGUF import through Android's Storage Access Framework.
- Two-part GGUF import: select both files in one picker action; the app validates the `00001-of-00002` and `00002-of-00002` names, copies both into app-private storage, and asks llama.cpp to load shard 1.
- Streaming local generation through the upstream `InferenceEngine` API.

## Importing the user's Qwen4 GGUF

1. Tap **Import GGUF model**.
2. In the Android file picker, multi-select both original shard files.
3. Keep both original filenames and select both together.
4. The app copies both files into its private `files/models` directory. This duplicates the model and therefore requires enough free internal storage for another full copy.
5. After import, the app loads the first shard. llama.cpp resolves the second shard from the matching filename.

The app currently targets ARM64 and Android API 33 or newer. The upstream binding's configured minimum SDK is 33.

## Build

GitHub Actions builds a debug APK on every push and on manual dispatch. The workflow downloads llama.cpp v1.1.1 as a separate checkout under `third_party/llama.cpp`; the upstream source is not vendored into this repository.

Download the `qwen4-phone-native-arm64-debug` artifact from the workflow run.

Local build prerequisites:
- JDK 17
- Android SDK
- Android NDK 29.0.13113456
- CMake 3.31.6
- Gradle 8.14.3

Then check out llama.cpp v1.1.1 into `third_party/llama.cpp` and run:

```bash
gradle assembleDebug
```

Output: `app/build/outputs/apk/debug/app-debug.apk`.

## Known limitations

- This is the llama.cpp engine path, not the custom Qwen4-Phone/NORD engine.
- Only ARM64 is packaged.
- Import currently expects exactly two GGUF shard files.
- Model import copies the files into app-private storage; it does not yet support zero-copy SAF paths.
- No model download manager, vision UI, tool calling UI, or OpenAI-compatible server UI yet.
- Large MoE models can exceed available RAM even when their files fit on storage. The APK build alone does not guarantee that a 35B model will load on a particular device.
