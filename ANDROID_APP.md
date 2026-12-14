# Android app (Phase 1)

This repository now includes a small Android companion app under `app/`.

## What works in this phase

- Compose-based Android UI.
- Connects to a running Qwen4 Phone HTTP server.
- Checks `GET /health`.
- Sends chat requests to `POST /v1/chat/completions`.
- Keeps the current conversation in memory.

## What is not integrated yet

The APK does **not** bundle the Qwen4 model, the native `nord` engine, or the model pack. It is a companion client for a server that is already running. The engine still uses the repository's documented phone setup and privileges.

## Build

GitHub Actions builds a debug APK on every push and on manual dispatch. Download the `qwen4-phone-debug-apk` artifact from the workflow run.

The local equivalent is:

```bash
gradle assembleDebug
```

The output is `app/build/outputs/apk/debug/app-debug.apk`.

## Next integration steps

1. Add a native Android build of the engine using the NDK and CMake/ndk-build.
2. Add a safe model-pack import/download manager with integrity checks.
3. Add explicit root capability detection and user-confirmed service controls.
4. Connect the UI to the local engine lifecycle and stream chat responses.
5. Add vision and model status once their native interfaces are available.
