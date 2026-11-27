# GenAI TTS Bridge

An experimental Android application working toward exposing Google's ML Kit
GenAI speech synthesis through Android's standard `TextToSpeech` API.

**Current stage: Milestone 0 — synthesis feasibility.** The application discovers
voices, downloads models, auditions speech, and captures emitted audio and timing
data. It is not yet a system TTS engine and cannot yet be selected in @Voice Aloud
Reader. The SDK's internal playback behavior must be resolved first.

## What is included

- Google's TTS quickstart, extracted into a standalone Kotlin/Groovy Gradle project.
- Locale selection, dynamic voice discovery, and model availability/downloads.
- Exact-voice selection with automatic fallback disabled.
- A checked voice row and an on-screen selected voice/locale label.
- Preview text retained after synthesis, a Stop button, and an Android TTS settings shortcut.
- App-private raw audio capture, chunk/status timings, and terminal-result metadata.
- Deterministic capture tests and a GitHub Actions debug build/test/lint workflow.

The original recognition, translation, and earcon demos have been removed.
Shared-backend extraction, persistent default preferences, the TTS service, reader
integration, and release APK publication are future milestones. See the
[implementation spec and checklist](docs/plans/implementation-spec.md).

## Requirements

- Supported ML Kit GenAI TTS hardware. The initial target is a **Galaxy S25 Ultra**;
  compatibility still needs testing on that device.
- Current Google **Speech Recognition & Synthesis** (`com.google.android.tts`).
- Network access to install voice models. Offline generation is a goal that must
  be verified after installation; this project has not yet demonstrated it.
- Android 8.0 / API 26 minimum for installation. Minimum SDK alone does not imply
  that GenAI voices are available on a device.

Check Google's current [supported devices and prerequisites](https://developers.google.com/ml-kit/genai/text-to-speech/android#prerequisites).
The pinned SDK is alpha and may change incompatibly.

## Build and install

Use Android Studio or a shell with **JDK 17 or 21**, Android SDK Platform 35,
Build Tools 34.0.0, and platform-tools installed. Set `ANDROID_HOME` to that SDK.
The Gradle 8.9 wrapper is included and checksum-pinned. AGP 8.7.3, Kotlin 2.3.0,
API 26/35, JVM target 17, and the ML Kit TTS dependency are retained from upstream.

```bash
export JAVA_HOME=/path/to/jdk-17-or-21
export ANDROID_HOME=/path/to/android-sdk
export GRADLE_USER_HOME=/tmp/opencode/genai-tts-bridge/gradle-home
./gradlew --project-cache-dir /tmp/opencode/genai-tts-bridge/project-cache \
  :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
adb install -r /tmp/opencode/genai-tts-bridge/build/app/outputs/apk/debug/app-debug.apk
```

Build outputs default to `/tmp/opencode/genai-tts-bridge/build`; set
`GENAI_TTS_BUILD_ROOT` to an absolute path to override it, including when using
Android Studio. Gradle caches follow `GRADLE_USER_HOME`; the shell command above
also relocates the project cache. Debug signing uses Android's local debug key;
no release signing keys or voice models are included.

## Audition and capture

1. Open **GenAI TTS Bridge** and query a locale, such as `en-US`.
2. Select a voice. Downloadable voices start downloading when selected.
3. Wait for **SDK reports model installed**, confirm the selected voice/locale
   shown above the list, enter non-sensitive preview text, and tap
   **Preview and capture**. The SDK may play speech itself.
4. Tap **Stop** to cancel. Interrupted or failed captures are retained as partial
   evidence. The screen is not forced to remain awake.
5. Follow the [Milestone 0 protocol](docs/feasibility.md) to export and characterize
   the data. Captured audio is not assumed to be WAV or any particular PCM format.

Captures are stored in `no_backup/captures/` inside the application sandbox,
excluded from Android backup, and never uploaded by application code. They
contain spoken audio plus locale, voice, text length, timing, and result data;
the app does not log or store the source text in diagnostic files. Input remains
in the text field and may be retained by Android view-state restoration.
Captures accumulate until you remove them or clear app data; monitor free space
during extended experiments. Google's SDK/service manages its own models and
network behavior.

### Recovering from error -9

`-9` is Android's `ERROR_NOT_INSTALLED_YET`: voice data is not usable by the
speech engine. It can occur even after ML Kit's model status reports available;
an Installed label is the SDK's report, not proof that speech will work.

- Update **Speech Recognition & Synthesis from Google** through Google Play and
  keep the device online while setting up the model.
- In version 0.1.0, fully close/reopen the bridge, query the locale, explicitly
  select the desired voice, and retry. This refreshes the SDK connection; it is
  a troubleshooting step, not a verified provider fix.
- Version 0.1.1 refreshes the SDK connection and rediscovers voices after a
  completed download, then checks the exact selected voice's status again.
  Error -9 marks that voice as rejected and explains the recovery path. Querying
  or previewing after the error refreshes the client. Reselecting the rejected
  voice explicitly requests model setup again, even if status says installed.
- The same voice and concrete locale are retained across refreshes. If that voice
  disappears, no replacement is chosen automatically. Downloads that end without
  a completion event, or leave an unavailable voice, are not reported as ready.

If -9 persists, report the selected voice/locale shown on screen, Android version,
and Google's speech app version. The post-download recovery still needs device
confirmation; this error alone does not establish that the bridge is infeasible.

## Feasibility gate

The public SDK exposes audio chunks and playback status but no documented
playback-disable option. No assumption about chunk format, complete utterances,
faster-than-real-time generation, screen-off operation, or offline support has
been validated on hardware. See [evidence and open questions](docs/feasibility.md).
The Android adapter must wait until synthesis-only behavior is established.

## License and provenance

[Apache 2.0](LICENSE). Derived from the
[Google ML Kit Speech Quickstart](https://github.com/googlesamples/mlkit/tree/8cb8b8792b28568c59a8bf70cb7af94522ffa1f6/android/speech),
upstream commit `8cb8b8792b28568c59a8bf70cb7af94522ffa1f6`.
See [NOTICE](NOTICE) for attribution and modifications. This is an independent
project, not an official Google product. Downloaded models are not covered by
this repository's source-code license.
