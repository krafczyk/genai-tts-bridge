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
- **Export capture** saves a lossless `.txt` bundle with Android's file picker, or shares a ZIP.
- A **Copy diagnostics** action for speech-provider versions and independent Android voice discovery.
- Explicit **Prepare voice data** using Android's exact-voice data-loading API, without playback.
- Deterministic capture tests and a GitHub Actions debug build/test/lint workflow.

The original recognition, translation, and earcon demos have been removed.
Shared-backend extraction, persistent default preferences, the TTS service, reader
integration, and release APK publication are future milestones. See the
[implementation spec and checklist](docs/plans/implementation-spec.md).

## Requirements

- Supported ML Kit GenAI TTS hardware. The device owner confirmed selected-voice
  preview and offline synthesis on **Galaxy S25 Ultra** (`SM-S938U1`, Android 17 / API 37).
- Current Google **Speech Recognition & Synthesis** (`com.google.android.tts`).
- Network access to install voice models. Offline synthesis after installation
  was verified by the device owner for the tested voice, with Wi-Fi/mobile data off.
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
excluded from Android backup, and never automatically uploaded. They
contain spoken audio plus locale, voice, text length, timing, and result data;
the app does not log or store the source text in diagnostic files. Input remains
in the text field and may be retained by Android view-state restoration.
Captures accumulate until you remove them or clear app data; monitor free space
during extended experiments. Google's SDK/service manages its own models and
network behavior.

### Export a capture for audio analysis (0.1.5)

1. Use known test text, select the voice, and run **Preview and capture**.
2. Wait for completion or a terminal error, then tap **Export capture**.
3. Choose **Save capture (.txt)**, select **Downloads** in Android's file picker,
   and save `genai-tts-capture.txt` (Android may add a number if that name exists).
4. In Chrome/OpenCode's attachment picker, open Downloads and attach that text
   file. Attach the file itself rather than pasting its contents into the chat.

This is a lossless text container, not just a report: it carries the original
capture ZIP as Base64, with its byte count and SHA-256. It retains all generated
audio in `audio.bin`, `events.tsv`, and `metadata.properties`. Base64 is encoding,
not encryption, so the spoken content remains recoverable. Use the short passage
below to keep the text attachment small. Source text is not added separately.

**Share capture (.zip)** remains available in the export menu for destinations
that accept ZIP files. Android's share chooser does not necessarily offer a local
Save action; it is separate from the document picker used by text export.

The latest finalized capture is chosen by metadata-file modification time, with
its original outcome preserved. Failed/cancelled captures (including zero-byte
audio) can be shared as diagnostic evidence. Missing, malformed, or byte-count-
inconsistent captures are skipped. Other files in the capture folder are excluded.
The ZIP is created in app-private cache; only the chosen archive gets a temporary
read grant through Android's share mechanism. Source captures are not modified.
Previous exports are retained for recipients and Android may evict cached copies.
Sharing requires a user tap and destination choice; the app performs no upload.
Text export prepares a private-cache snapshot before opening the picker and
preserves that snapshot's filename across activity recreation. Controls remain
busy until the picker returns. Cancellation leaves source captures intact;
an interrupted destination write can leave an incomplete document, which must
not be treated as a valid bundle. Retry the export in that case.

Text bundle format: first line `GENAI_TTS_CAPTURE_TEXT_V1`, then
`archive_bytes=<decimal>`, `archive_sha256=<hex>`, and `payload_encoding=base64`.
A blank line separates the header from the Base64 payload through EOF. Payload
lines are at most 76 characters. Decode the payload, verify its length and SHA-256
against the header, then inspect the reconstructed ZIP. The app also verifies
the source ZIP remained unchanged while creating the text bundle.

For a reproducible completeness test, use:

> Beginning of the audio test. One, two, three, four, five. The morning was clear
> and bright. A gentle breeze stirred the leaves. End of the audio test.

Compare the decoded capture with both markers and the full spoken passage.
Raw audio may not identify its own encoding/rate/channels, so export alone does
not establish a PCM format or a supported synthesis-only mode.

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
  Error -9 marks that voice as rejected. Querying or previewing after the error
  refreshes the client. Versions 0.1.1/0.1.2 also attempted another SDK download
  when reselecting a rejected voice; the SDK immediately reports completion when
  its model status is already AVAILABLE, so that attempt does not reinstall data.
- The same voice and concrete locale are retained across refreshes. If that voice
  disappears, no replacement is chosen automatically. Downloads that end without
  a completion event, or leave an unavailable voice, are not reported as ready.

If -9 persists, report the selected voice/locale shown on screen, Android version,
and Google's speech app version. Version 0.1.2 provides **Copy diagnostics** next
to Android TTS settings: select the failing voice, reproduce the error, tap the
button, and paste the clipboard report into the conversation or issue.

The report contains app/SDK/provider/Android versions, phone manufacturer/model,
selected voice/locale, the current SDK model status, and the last synthesis error
for that voice in this activity session. It independently requests a read-only
connection to Google's Android speech engine and lists registered engine packages,
the system default, and same-language/star voice identifiers with network and
not-installed flags. It includes neither preview text nor audio, and is copied
only when you tap the button; no diagnostic upload is performed.

The probe never speaks, sets a voice, changes your default engine, or installs
anything. Its connection is closed after success, failure, timeout, Stop, or
activity destruction. Ten-second coroutine deadlines cover SDK readiness and
probe initialization; blocking platform calls may finish later. Unknown voice
catalogs are reported as unknown rather than mistaken for an empty catalog.
Android can fall back to another engine if the requested Google binding fails,
so the report labels the requested engine and system default separately. A
matching name is diagnostic evidence, not proof that synthesis works.

The reporting phone's 0.1.2 diagnostics showed that `en-us-x-star02-local`
exists but has Android's `notInstalled` feature, while ML Kit reports AVAILABLE.
The other US English star voices also require additional engine data; ordinary
US English voices were marked installed. Preparation in 0.1.3 subsequently timed
out. The user then switched the preferred TTS engine from Samsung to Google and
reported successful, better-sounding GenAI previews without another download.
Offline synthesis also worked with both Wi-Fi and mobile data off.

The earlier probe already reported Google as the system default, so the exact
effect of switching (engine routing versus service refresh) remains unresolved.
This result means the missing-data flag cannot be treated as an authoritative
failure gate in this setup. Successful synthesis is stronger evidence.

### Prepare the exact Android voice's additional data (0.1.3)

Android [documents](https://developer.android.com/reference/android/speech/tts/TextToSpeech.Engine#KEY_FEATURE_NOT_INSTALLED)
that `setVoice()` triggers additional data loading for a voice with `notInstalled`.
Until it finishes, speech can return -9. This is separate from the SDK's model
status, whose public `download()` is a no-op once it reports AVAILABLE.

1. Stay online, query `en-US`, and select `en-us-x-star02`.
2. Tap **Prepare voice data**. The app requests the one exact offline Android
   voice matching that name and locale, without speaking or changing your system
   default. Missing, ambiguous, wrong-locale, or network-only alternatives are refused.
3. Wait up to two minutes. The app retains the connection and polls that same
   voice until its `notInstalled` flag clears. Stop or activity destruction closes
   the connection; the provider may continue its own background download.
4. If the engine reports data available, tap **Preview and capture** explicitly.
   Readiness is still a provider report; a successful utterance is the next check.
5. If preparation times out or is rejected, tap **Copy diagnostics** and share
   its result. Version 2 of the report includes the last selected voice's
   preparation outcome. Google's TTS settings / Install voice data is a supported
   manual path, but whether it exposes the star voices is not yet verified.

This targeted recovery uses public Android APIs and is grounded in the reported
missing-data flag. Its effectiveness on the reporting phone remains unverified.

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
