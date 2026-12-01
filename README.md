# GenAI TTS Bridge

An experimental Android application working toward exposing Google's ML Kit
GenAI speech synthesis through Android's standard `TextToSpeech` API.

**Milestone 0 — synthesis feasibility: passed on the tested S25 Ultra.** The
application discovers voices, downloads models, auditions speech, and captures
emitted audio and timing data. **Version 0.2.0 adds an experimental US-English
Android TTS engine for Android/@Voice testing.** The owner confirmed successful
basic text rendering through @Voice; extended reader behavior is still being evaluated.
**0.2.3 adds engine suspension/disconnection and selectable reader startup buffering**,
including immediate streaming and the full-generation mode from 0.2.2. The owner
reports that 0.2.2 is no longer failing as before, but has a long wait before speech.
Early streaming is a new phone experiment, not yet a verified latency/reliability fix.
A reported
equation omission is reproduced in Google's direct output; it is not fixed here.
Public Android file synthesis produced the
same audio as the GenAI preview without audible playback on the tested S25 Ultra. All eight voices rendered
correctly according to the owner; the evidence and next integration work are
tracked in the [feasibility guide](docs/feasibility.md).

## What is included

- An experimental standard Android TTS service exposing discovered offline US GenAI
  voices, exact voice selection, reader-requested speed, synchronous PCM output,
  and Stop/recovery. See the [reader prototype guide](docs/reader-prototype.md).
- An explicit **Use selected voice as engine default** settings action for en-US.
- **Engine controls**: suspend/cancel owned work and block new provider connections
  until explicitly enabled; select Immediate, 250 ms (default), 1 s, 3 s or Full
  generation startup buffering. Settings clients are lazy and close after operations.
  Disconnection cannot guarantee Google's GPU-model eviction or measured battery savings.
- **About** shows installed version/build and provider/device metadata. Its
  **View reader log** button opens a separate selectable log screen with Refresh/Copy.
- **Copy diagnostics → Reader request trace**: bounded in-memory stages, settings,
  lengths, byte counts, timing, provider completion and Android callback results;
  no book text/audio and no provider query. The menu also opens the Reader Log
  screen or runs the existing provider report.
- Google's TTS quickstart, extracted into a standalone Kotlin/Groovy Gradle project.
- Locale selection, dynamic voice discovery, and model availability/downloads.
- Exact-voice selection with automatic fallback disabled.
- A checked voice row and an on-screen selected voice/locale label.
- Preview text retained after synthesis, a Stop button, and an Android TTS settings shortcut.
- App-private raw audio capture, chunk/status timings, and terminal-result metadata.
- **Export capture** saves a lossless `.txt` bundle with Android's file picker, or shares a ZIP.
- A **Copy diagnostics** action for speech-provider versions and independent Android voice discovery.
- Explicit **Prepare voice data** using Android's exact-voice data-loading API, without playback.
- **Test file synthesis** using public Android APIs, with provider-reported format and a separately
  saveable audio file; silent, complete star02 output verified on the tested S25 Ultra.
- A requested file-rate selector (0.9×, 1.0×, 1.2×, 1.4×, 1.6×, 2.0×) for testing
  native Google speed control; star02 captures confirm progressively changing pace
  across the six tested settings on the reporting phone.
- Deterministic capture tests and a GitHub Actions debug build/test/lint workflow.

The original recognition, translation, and earcon demos have been removed.
Further Android/@Voice device verification, long-running reader tests, broader locale/pitch
support, and release APK publication remain future work. See the
[implementation spec and checklist](docs/plans/implementation-spec.md).

## Requirements

- Supported ML Kit GenAI TTS hardware. The device owner confirmed selected-voice
  preview and offline synthesis on **Galaxy S25 Ultra** (`SM-S938U1`, Android 17 / API 37).
- Current Google **Speech Recognition & Synthesis** (`com.google.android.tts`).
- Network access to install voice models. Offline synthesis after installation
  was verified by the device owner for star02 through both SDK preview and public
  file synthesis. The file test used airplane mode on with Wi-Fi/Bluetooth off.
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
also relocates the project cache. Maintainer builds use the ignored dedicated test
key at `.signing/test.keystore`, or `GENAI_TTS_DEBUG_KEYSTORE` pointing to that same
key. Other clones use Android's ordinary local debug key and are not update-compatible
with published APKs. No signing keys or voice models are included in Git.
See [test signing and APK updates](docs/test-signing.md) for CI signing, certificate
verification, private-key backup and the one-time migration from older test APKs.

## Try the Android / @Voice prototype (0.2.3)

Query `en-US`, select an installed voice, and tap **Use selected voice as engine
default**. Select **GenAI TTS Bridge** in Android TTS settings and try the sample,
then select it in @Voice. Keep pitch normal; use the reader's rate setting within
0.5–2.0×. The file-test rate selector is separate. Follow the
[step-by-step phone protocol](docs/reader-prototype.md) for setup, Stop/recovery,
and follow-up reader checks. Successful earlier file tests are not a service test.

Reader synthesis uses real PCM through an independent Google-targeted connection,
with its client default pinned to Google to prevent fallback into the bridge.
It never invokes SDK preview playback. Reader text/audio is not logged or captured.
Each request spools exact PCM to a capped 64 MiB private temporary file on an
independent producer. Android output can start after the selected amount of generated
audio, or after complete successful generation in Full mode. Streaming overlaps
generation/playback; a late provider error can follow a spoken prefix. Playback never
holds the spool lock or controls provider draining. Temporary WAV/PCM files are deleted after
requests, with scoped orphan cleanup at service startup. Android owns playback and queueing.

Open **Engine controls** to change startup buffering for the next request. Immediate
adds no deliberate startup wait, but still has provider connection/generation latency
and disk-backed decoupling. It is not literally zero buffering. Full generation retains
the 0.2.2 behavior. When done, stop the reader and tap **Suspend engine and disconnect**.
This setting survives process restart and prevents further bridge provider work until
**Enable engine** is tapped. No voice model is deleted. Google's APIs expose client
stop/close/shutdown, not a guaranteed GPU-unload command; model residency and ongoing
battery use cannot be inferred from a bound client or resident GPU memory alone.
See the [engine controls and phone protocol](docs/reader-prototype.md#engine-controls-and-startup-buffering--023).

Open **About** to check the installed version/build. For a reader error, immediately
open **About → View reader log → Copy log** (or **Copy diagnostics → Reader request
trace (no provider query)**) and paste the result into the report. It contains up to
eight recent requests, including live progress, and disappears when the app
process exits. Do this before repeated retries or restarting the app. The trace
distinguishes a provider-reported error from catalog failure, provider-wait timeout,
and rejected output; a bare Android `ERROR_SERVICE` (`-4`) cannot make that distinction.
**Export capture** still exports only explicit app experiments, not reader requests.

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

### Test synthesis without speaker playback (0.1.6)

1. Query `en-US` and select the same voice that worked in preview, such as
   `en-us-x-star02`. Keep the short default passage for this first test.
2. Leave media volume audible, then tap **Test file synthesis**. Wait for its
   result (up to two minutes). **Did you hear any speech during this step?**
   The app calls Android's file-synthesis API and does not play the resulting file.
3. Record the displayed result, including sample rate, channels, and encoding.
   A completed request is not yet proof of complete speech or no provider playback.
4. Before running another preview, choose **Export capture → Save capture (.txt)**,
   save it in Downloads, and attach the file to the conversation. A failed test's
   text bundle is useful too; it retains the failure code and partial output.
5. If the test completed, choose **Export capture → Save synthesized audio (.wav)**.
   Save it in Downloads, then explicitly open it in an audio player. Confirm that
   it uses the intended GenAI voice and includes the complete default passage,
   from “The morning” through “a church bell rang.” Note any gaps or distortion.

The file experiment uses a separate owned Google Android TTS connection, selects
one exact offline name/locale match, and verifies the selection. It does not use
muting or routing tricks. The engine's missing-data flag is recorded but does not
prevent an actual request, since that flag remained set on the phone with working
GenAI preview. Missing/ambiguous voices and selection rejection fail explicitly.
Stop, timeout, and activity destruction stop/close the owned connection. Input is
limited to Android's advertised maximum; errors do not trigger fallback speech.
Android may fall back when binding an engine, so compare the saved voice with the
GenAI preview; selected-name metadata alone is not proof of acoustic identity.

Capture metadata identifies `source=android_synthesize_to_file`, the exact
`platform_voice`, and format from `onBeginSynthesis()`. `audio.bin` still contains
unmodified callback PCM; `synthesis.wav` is the actual provider-written file, not
a fabricated header. Format/channel changes, misaligned chunks, missing format,
missing DONE, empty audio, or empty output cannot be marked completed. Exported
`.txt`/`.zip` bundles include that fixed additional file when present, even for
partial outcomes. Direct `.wav` saving requires the latest eligible capture to
be a completed file experiment; it does not silently save an older successful run.

After this focused test succeeds without audible output, repeat offline with
Wi-Fi/mobile data off, then try a longer passage and cancellation. See the
[feasibility guide](docs/feasibility.md) for the recorded results and integration checks.

### Compare requested speech rates (0.1.8)

The **Requested file rate (test only)** selector offers **0.9×, 1.0×, 1.2×, 1.4×,
1.6×, and 2.0×**, defaulting to 1.0×. Version 0.1.8 adds the three higher rates;
0.1.7 offers the original three. It applies only to **Test file synthesis**, not
**Preview and capture**. Selection survives activity recreation but is not a saved app preference.
Each file test explicitly calls public Android `setSpeechRate()` on its owned
connection after exact voice selection and before queuing synthesis. No resampling,
time-stretching, playback-speed change, or replacement WAV header is performed.

1. Install 0.1.8 over the existing app. Query `en-US`, select `en-us-x-star02`, and
   use the same short default passage for every rate. Keep media volume audible.
2. Select **1.0×**, then tap **Test file synthesis**. Note any unexpected speech
   during generation. After completion, export **Save capture (.txt)** and
   **Save synthesized audio (.wav)** before running another request.
3. Repeat with **1.4×**, **1.6×**, then **2.0×**, keeping text and voice unchanged.
   Give the exported files distinct names such as `rate-1.0.txt` / `rate-1.0.wav`,
   `rate-1.4.txt` / `rate-1.4.wav`, `rate-1.6.txt` / `rate-1.6.wav`, and
   `rate-2.0.txt` / `rate-2.0.wav`. The 0.9× and 1.2× choices remain available.
4. Play all four WAVs at the player's normal **1×** speed. Report whether pace
   changes, speech remains complete/natural, and voice/pitch still sound right.
   Send all four text captures for PCM/duration comparison. If a rate fails,
   export that failed capture before trying another rate; no fallback is queued.

Metadata adds `requested_speech_rate` to each file experiment, including failed
and cancelled ones. `SPEECH_RATE_ACCEPTED_<rate>` records setter success; rejection
records `speech_rate_rejected` and queues no synthesis. Older captures have no
rate field; their rate must not be inferred from the current UI selection.
**Acceptance is not proof of effect:** Google may ignore the requested rate or
apply it differently for GenAI voices. Compare actual audio duration/content,
not the time the synthesis operation takes. Exact reciprocal duration scaling
is not required. On the tested phone, star02's 120-character passage measured
7.427 s at 0.9×, 7.080 s at 1.0×, and 5.763 s at 1.2×; the owner also heard the
pace change. The follow-up measured 4.930 s at 1.4×, 4.327 s at 1.6×, and
3.488 s at 2.0×, with successful owner-reported speech and no observed duration
plateau through 2.0×. These comparisons use the earlier 1.0× capture; no new
baseline was supplied in the higher-rate batch. This verifies an effect for the
tested settings, not an exact multiplier or all-voice guarantee. See the
[rate comparison evidence](docs/feasibility.md#verified-rate-comparison--star02).
Android documents 0.5/1.0/2.0 as examples but does not specify an upper limit;
the ML Kit GenAI guide documents no rate range. The selector's 2.0× maximum is
an experiment choice, not an established Google provider maximum. Rates above
2.0× and other voices' rate behavior remain unverified.

### Export a capture for audio analysis (0.1.5 and later)

1. Use known test text, select the voice, and run **Preview and capture**.
2. Wait for completion or a terminal error, then tap **Export capture**.
3. Choose **Save capture (.txt)**, select **Downloads** in Android's file picker,
   and save `genai-tts-capture.txt` (Android may add a number if that name exists).
4. In Chrome/OpenCode's attachment picker, open Downloads and attach that text
   file. Attach the file itself rather than pasting its contents into the chat.

This is a lossless text container, not just a report: it carries the original
capture ZIP as Base64, with its byte count and SHA-256. It retains all generated
audio in `audio.bin`, `events.tsv`, and `metadata.properties`, plus `synthesis.wav`
for Android file experiments when present. Base64 is encoding,
not encryption, so the spoken content remains recoverable. Use the short passage
below to keep the text attachment small. Source text is not added separately.

**Share capture (.zip)** remains available in the export menu for destinations
that accept ZIP files. Android's share chooser does not necessarily offer a local
Save action; it is separate from the document picker used by text export.

The latest finalized capture is chosen by metadata-file modification time, with
its original outcome preserved. Failed/cancelled captures (including zero-byte
audio) can be shared as diagnostic evidence. Missing, malformed, or byte-count-
inconsistent captures are skipped, including mismatched provider-file sizes.
Other files in the capture folder are excluded.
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
playback-disable option. Selected-voice preview and offline operation were reported
on the S25 Ultra. The public Android file experiment then returned complete
24 kHz mono PCM16 little-endian speech without audible playback, confirmed by the
owner. Its provider-written WAV payload exactly matches both the callbacks and
the earlier GenAI SDK preview capture. The 7.08-second passage completed in
2.194 seconds; a follow-up 169-character request produced different, good-sounding
11.4-second audio in 2.998 seconds. A longer 3,942-character file request produced
237.48 seconds of audio in 15.662 seconds while the owner promptly locked the
screen and returned after about a minute; synthesis was silent and the WAV sounded
correct. Cold inference speed, provider caching, and deep-sleep behavior remain
unknown. The owner confirmed the preceding short file test was silent and offline,
with airplane mode on and Wi-Fi/Bluetooth off. A long-request Stop test retained
partial audio with `outcome=cancelled` and no DONE; its provider file had an
unfinished WAV header, correctly preserved as partial evidence. The owner reported
correct rendering for all eight voices; recovery after cancellation succeeded with
a complete long request whose audio exactly matches the earlier known-good long
WAV. Stop latency remains unmeasured. See
[evidence and open questions](docs/feasibility.md).
**The feasibility gate has passed for the tested device.** Version 0.2.0 implements
a prototype backend and Android service using the public Google-bound file-synthesis
path. Detailed activity-only offline/screen-off/cancellation evidence is for star02, not every
voice. Android/@Voice integration, service lifecycle and queue handling, deep-sleep
behavior, and 30-minute narration remain to be tested after implementation.

## License and provenance

[Apache 2.0](LICENSE). Derived from the
[Google ML Kit Speech Quickstart](https://github.com/googlesamples/mlkit/tree/8cb8b8792b28568c59a8bf70cb7af94522ffa1f6/android/speech),
upstream commit `8cb8b8792b28568c59a8bf70cb7af94522ffa1f6`.
See [NOTICE](NOTICE) for attribution and modifications. This is an independent
project, not an official Google product. Downloaded models are not covered by
this repository's source-code license.
