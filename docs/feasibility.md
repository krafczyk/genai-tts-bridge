# Milestone 0 — synthesis feasibility

## Current evidence

**Gate: OPEN. Do not implement the TTS adapter yet.**

The unmodified Google sample at commit
`8cb8b8792b28568c59a8bf70cb7af94522ffa1f6` compiled successfully using its
original build files, AGP 8.7.3, Kotlin 2.3.0, Gradle 8.9, JDK 21, and Android
SDK 35. Build outputs were redirected with an external Gradle init script; no
sample source was changed for that baseline build.

Published API inspection:

- [`SpeechSynthesizer`](https://developers.google.com/android/reference/com/google/mlkit/genai/texttospeech/SpeechSynthesizer)
  exposes voice queries, model status/downloads, synthesize, stop, and close.
  Its example labels START/DONE as playback start/finish.
- [`SpeechSynthesizerRequest`](https://developers.google.com/android/reference/com/google/mlkit/genai/texttospeech/SpeechSynthesizerRequest)
  takes input, audio attributes, and queue mode; no playback-enable flag is documented.
- [`SpeechSynthesizerOptions.Builder`](https://developers.google.com/android/reference/com/google/mlkit/genai/texttospeech/SpeechSynthesizerOptions.Builder)
  documents locale, executor, fallback, speech mappings, and earcons; no playback
  disable option is documented.
- [`AudioAvailable`](https://developers.google.com/android/reference/com/google/mlkit/genai/texttospeech/SpeechSynthesizerResponse.AudioAvailable)
  documents a byte array without PCM-format metadata.

These findings identify an unresolved API limitation; they do not prove mandatory
playback or establish an audio format. Volume muting, audio-routing tricks, private
APIs, and dummy output are not acceptable evidence of supported synthesis-only use.

No Android device was connected during project initialization (`adb devices -l`
returned no devices). Subsequent device-owner tests confirmed selected GenAI voice
preview and offline synthesis on the S25 Ultra; remaining audio/playback questions
are unverified. Setup failures and their reported resolution are recorded below.

The extracted feasibility application also passed `:app:assembleDebug`,
`:app:testDebugUnitTest` (four tests), and `:app:lintDebug` using the included
checksum-verified wrapper on JDK 21. APK inspection confirmed application ID
`org.genaitts.bridge`, minimum/target API 26/35, the TTS activity launcher, and
bundled LICENSE/NOTICE assets. No release build or hardware test was run.
Lint has no errors and five non-blocking warnings: four dependency-update notices
for deliberately retained upstream versions, and a recommendation to add modern
data-extraction rules. Captures use Android's always-excluded `noBackupFilesDir`;
`allowBackup=false` is also set. Broader app-state backup policy can be revisited
when persistent preferences are added.

| Question | Status |
| --- | --- |
| All eight documented voices available/auditioned | Pending device |
| Selected GenAI voice preview | Device owner confirmed on S25 Ultra after selecting Google engine |
| Chunks contain full utterance | Successful 59-chunk capture verified; spoken-content comparison pending |
| Container / encoding / byte order | Android callback audio; signal strongly supports raw signed PCM16 little-endian; format callback unavailable through SDK |
| Channel count / sample rate | Mono / 24 kHz is a timing-consistent hypothesis; provider confirmation pending |
| Generation speed vs playback | This short capture shows buffered, roughly real-time delivery under the mono / 24 kHz hypothesis; unpaced generation speed unknown |
| Supported playback-disable mechanism | None found in public API; unresolved |
| Screen-off synthesis | Pending device |
| Airplane-mode synthesis after installation | Device owner confirmed for tested voice, Wi-Fi and mobile data off |
| Cancellation stops playback and chunk production | Pending device |

## Reported post-download error -9

A user reported selecting what they believed was `star02`, seeing a download
progress bar followed by readiness, then seeing all voices marked installed.
Preview failed with `Synthesis failed with SDK error -9`. The original UI did
not identify the selected voice clearly. A subsequent screenshot of 0.1.1
confirmed `en-us-x-star02` with locale `en-US`, a selected row, SDK-installed
labels on other visible voices, and the same -9 rejection. The recovery attempt
therefore did not establish a fix. The subsequent 0.1.2 report supplied device,
Android, provider-version, and voice-flag evidence summarized below. The later
successful capture is analyzed separately below.

The application only invoked synthesis after `checkStatus(voice)` returned
AVAILABLE. Android defines -9 as `ERROR_NOT_INSTALLED_YET` (unfinished voice-data
download). Inspection of the pinned SDK also shows a path that returns this code
when its model-management API and the Android Google TTS engine's exact voice
list do not agree, with fallback disabled. Thus the error does not prove that
the user skipped model installation. Its device-specific cause is unresolved.

Version 0.1.1 adds a selected voice/locale label and checked list row. After a
completed download, the activity finishes collecting that flow, replaces its
owned SDK client using public close/getClient calls, rediscovers voices, retains
the exact voice/locale, and rechecks status. It does not claim readiness from a
download event alone or silently substitute a different voice. An error -9 marks
the voice as rejected; reselecting it explicitly retries the public download
operation even if the SDK still reports AVAILABLE. Query/preview after rejection
also refresh the connection. No synthesis is retried automatically.

These changes improve setup recovery and diagnosis. Clearing stale state is a
hypothesis, not a confirmed fix for the provider's -9 result. Retest the same
voice/locale on the reporting device; if it still fails, collect the Google
speech app version and the failed capture's metadata/events before changing SDK
or voice-matching behavior. Do not enable fallback just to make the error vanish.

The 0.1.1 debug APK builds locally, all four existing capture tests pass, and
`:app:lintDebug` passes. These checks do not exercise the provider's download or
voice-registration behavior. No device was connected for verification of the
new recovery flow or selection UI.

### Diagnostic build 0.1.2

The next investigation step is an explicit **Copy diagnostics** action. It
records version/device/selected-voice metadata and SDK model readiness, then
independently inspects Android's public TTS service/voice catalogs. The probe
requests Google explicitly, never synthesizes or sets a voice, and closes its
own connection on every outcome. Preview text/audio and provider exception
messages are excluded; only a user tap copies the report to the clipboard.

The report records the requested engine and system default separately, since
Android may fall back on a failed Google binding. An unreadable catalog remains
unknown. It reports full names, locales, network requirements, and Android's
not-installed flag for relevant voices. A name-only comparison strips just a
terminal `-local` to mirror the pinned SDK's lookup, for diagnosis only; neither
name matching nor SDK AVAILABLE implies synthesis success. The probe is a fresh
independent connection and cannot inspect the SDK's private cached connection.

Expected evidence: whether Google is registered, which provider version is
installed, and whether the failed voice appears in the independent Android
catalog. A missing voice supports investigating registration/provider rollout;
a present voice means the cached SDK path and actual synthesis callback still
need investigation. No diagnosis is inferred before collecting the report.

Local verification: the debug APK builds; all 16 JVM tests pass, including
diagnostic matching/unknown-catalog formatting and probe success, exception,
timeout, cancellation, caller-timeout, and cleanup-failure cases. Android lint
passes with non-blocking dependency/backup-policy recommendations. Tests use
fake engine probes and virtual coroutine time. The subsequent pasted report
confirms that the reporting phone exercised the real probe and clipboard action.

### Confirmed additional-data discrepancy and 0.1.3 recovery

Technical evidence from the 0.1.2 report:

- Device: Samsung `SM-S938U1`, Android 17 / API 37.
- Google speech package: `googletts.google-speech-apk_20261026.00_p0.1007071969`,
  version code `210698265`.
- Google was registered and the system default; the probe initialized, reporting
  633 platform voices and one name match for `en-us-x-star02` / `en-US`.
- SDK status was AVAILABLE (3), with last synthesis error -9.
- The matching `en-us-x-star02-local` was offline-capable (`network=false`) but
  had `not_installed=true`. All eight listed US English star voices had that flag;
  ordinary US English voices such as `en-us-x-iob-local` did not.

This report does not support the earlier missing-name hypothesis. It establishes
a distinction between SDK model installation and additional engine-side voice
data. It does not establish why the provider has not completed that extra data
installation, nor that offline synthesis works.

Inspection of the pinned SDK's download flow confirms that AVAILABLE immediately
emits DownloadCompleted without making another download request. The 0.1.1/0.1.2
reselection retry therefore cannot force reinstallation. Version 0.1.3 removes
that ineffective retry and explains the actual next step.

Android documents that selecting a voice with `KEY_FEATURE_NOT_INSTALLED` using
`TextToSpeech.setVoice()` triggers additional data loading. **Prepare voice data**
uses that supported path: find one exact offline name/locale match, select it on
an independent owned connection, verify exact selection, and poll the same voice
for up to two minutes until the flag clears. It never speaks, changes defaults,
or chooses a substitute. It closes on success, failure, cancellation, or deadline;
provider-owned background downloads may outlive the connection. The diagnostic
action itself remains read-only, and report version 2 includes preparation status.

READY/ALREADY_READY only means the provider no longer advertises missing data.
It does not prove speech generation. The user must explicitly preview the same
voice next; real-device effectiveness remains pending. A preparation timeout or
selection rejection should be captured with Copy diagnostics. Google's public
Install voice data settings are another supported entry point, but whether they
offer these star voices is unknown.

Local 0.1.3 verification: assembleDebug, all 29 JVM tests, and lintDebug pass.
Preparation tests cover delayed readiness of the exact voice, already-ready
state, missing/ambiguous/network/wrong-locale alternatives, rejected selection,
pending-data timeout, changed voice, unreadable catalog, provider exception,
explicit cancellation, and caller timeout. These use fake installers and virtual
time. The actual Google provider's additional-data download remains unverified
until the reporting phone runs Prepare voice data and previews the same voice.

References:
[Android not-installed voice feature](https://developer.android.com/reference/android/speech/tts/TextToSpeech.Engine#KEY_FEATURE_NOT_INSTALLED),
[Google voice-data settings](https://support.google.com/accessibility/android/answer/6006983).

### Reported resolution and offline test

The 0.1.3 preparation attempt returned TIMED_OUT. The follow-up report still
listed `en-us-x-star02-local` with `not_installed=true`, while SDK status remained
AVAILABLE. No Google download-progress or network-timeout evidence was recorded;
TIMED_OUT described the app's readiness wait, not a provider-reported download failure.

The device owner then reported having Samsung selected in TTS settings, switching
to Google, and obtaining successful GenAI previews in this app without another
download. The app's explicit voice sounded better than Google's generic settings
sample. The earlier diagnostic already named Google as the system default, so
these reports do not distinguish a routing change from reinitialization/service
refresh. Neither the preparation operation nor the flag itself is established
as the cause of the eventual success. The existing model download likely worked.

The user subsequently confirmed successful preview in airplane mode and explicitly
confirmed Wi-Fi was also off. This verifies offline synthesis after installation
for the tested voice on this S25 Ultra. It does not verify all voices, a background
service, screen-off behavior, continuous narration, or captured audio completeness.

### Capture sharing build 0.1.4

**Share capture** creates a ZIP of the latest finalized capture's audio.bin,
events.tsv, and metadata.properties. It preserves failed/cancelled outcomes and
zero-byte output as evidence; it does not relabel them successful. Captures with
missing/malformed metadata or inconsistent declared/audio byte counts are skipped.
Only fixed known filenames are included, source data is preserved, and cancelled
or failed exports remove the new partial archive. Export is serialized with UI
operations and uses bounded copy buffers outside the main thread.

Archives remain in app-private cache. A non-exported FileProvider exposes only
the capture-exports cache subdirectory, and the explicit Android share action
grants read access only to the selected archive. No upload, writable URI grant,
public capture directory, or preview-text file is created.

To investigate, generate the known beginning/end-marker passage in the README,
share its ZIP, and compare the full decoded audio against that passage. Inspect
chunk byte counts and monotonic timings, determine whether the bytes are framed
or raw, and establish rate/channels/encoding from supported metadata or independent
evidence. Raw bytes alone may not establish a unique PCM format. A complete valid
capture still does not prove SDK playback can be disabled; that API question is
a separate gate. A public Android synthesizeToFile experiment is a potential
supported alternative if the ML Kit synthesis API has mandatory playback; it has
not been implemented or verified here.

Local 0.1.4 verification: assembleDebug, all 36 JVM tests, and lintDebug pass.
Archive tests cover byte-for-byte contents, fixed-file scope, latest finalized
selection, zero-byte failed outcomes, malformed/inconsistent capture skipping,
destination failure, cancellation cleanup, and preservation of prior exports.
Merged-manifest inspection confirms the non-exported capture FileProvider and
0.1.4 identity. The user subsequently shared the ZIP through email and downloaded
it successfully, confirming that recipient access worked. No local Save target
was available in the share sheet, and OpenCode's browser attachment UI accepted
images/PDF/text rather than ZIP. The audio has therefore not yet reached this
environment for analysis.

### Text attachment and direct-save build 0.1.5

**Export capture → Save capture (.txt)** uses Android's CreateDocument contract
with MIME `text/plain`, so the user can choose Downloads directly. A private-cache
snapshot is prepared first; a pending cache filename is retained across picker
recreation. No broad storage permission, persistent destination grant, or automatic
upload is used. Cancelling the picker leaves captures untouched. I/O interruption
may leave a partial destination document, and that is reported as a failed save.

The ASCII bundle begins with `GENAI_TTS_CAPTURE_TEXT_V1`, decimal `archive_bytes`,
hex `archive_sha256`, and `payload_encoding=base64`; one blank line precedes
76-column Base64 through EOF. Decoding reconstructs the original ZIP byte-for-byte.
Verify the decoded size and SHA-256 before interpreting any contents. Base64 is
not encryption and includes the generated audio. ZIP sharing remains a separate
menu option; the content/capture-selection policy is unchanged.

This addresses the reported phone-save and text-only attachment constraints;
it does not itself establish audio format, completeness, or playback control.

Local 0.1.5 verification: assembleDebug, all 43 JVM tests, and lintDebug pass.
Text-export tests recover the ZIP byte-for-byte, verify size/SHA-256 and ASCII
wrapping, and cover missing source, invalid destination, hashing/encoding
cancellation, same-length source mutation, partial-file cleanup, and prior-export
preservation. The real Android document picker, rotation while it is open, browser
attachment acceptance, and device audio decoding still need device-side confirmation.

### First verified device capture — 2026-11-28

The device owner supplied the text bundle from the default 120-character preview
passage. Recovery from the submitted attachment text verified all of the following
before inspecting the contents:

- Decoded archive length: 263,719 bytes.
- Archive SHA-256:
  `e0cef5a31a048710c29c3b2572e9b2ca24fd7a136fc292926f2c3a1304971605`.
- Exactly the three expected ZIP entries, each with a valid CRC: `audio.bin`
  (339,840 bytes), `events.tsv` (1,393 bytes), and `metadata.properties` (322 bytes).
- Metadata: `en-us-x-star02`, `en-US`, pinned SDK `1.0.0-alpha1`,
  `outcome=completed`, 59 chunks. Every chunk is 5,760 bytes, their sum matches
  the audio file and metadata, and event timestamps are monotonic.

This confirms receipt of an intact, nonempty successful capture through the text
export/upload workflow. The capture does not encode the app version or network
state, so those cannot be independently established from these files. Picker
rotation/recreation remains untested. Original capture artifacts remain outside
Git under `/tmp/opencode/genai-tts-bridge/device-captures/e0cef5a31a04/`.

Collector timing, relative to capture creation:

| Event / interval | Seconds |
| --- | ---: |
| Preflight AVAILABLE | 0.000236 |
| START | 1.170242 |
| First audio chunk | 1.170295 |
| Last audio chunk | 7.275740 |
| DONE | 8.287776 |
| Capture close / metadata elapsed | 8.290294 |
| First to last audio chunk | 6.105444 |
| Last audio chunk to DONE | 1.012037 |

The first six chunks arrive within 0.218 ms; the median inter-chunk interval over
the whole capture is 125.966 ms. Thus collector arrival includes buffering rather
than directly measuring model inference. In particular, the last chunk arrives
about a second before DONE, consistent with Android's documented distinction
between generated audio and completed playback.

**Audio interpretation:** `file` identifies generic data; `ffprobe` selects its
extension-driven binary-text demuxer, which is not evidence of an audio container.
Interpreting the bytes as signed little-endian 16-bit samples gives 169,920 samples,
range -16,879 to 16,950, RMS 1,710.69, and adjacent-sample correlation 0.926.
Big-endian 16-bit and 8-bit interpretations have much weaker correlation (0.101
and 0.003 respectively); float32 little-endian produces about 14.4% nonfinite
values. These observations strongly support PCM16 little-endian, but do not by
themselves establish channel count or sample rate.

Under the **unconfirmed mono / 24,000 Hz assumption**, each chunk represents
120 ms, and total audio duration is 7.080 s. START to DONE is 7.117534 s, only
37.534 ms longer. This supports that format hypothesis and buffered, roughly
real-time delivery for this short sample. It does not establish unpaced generation
speed or behavior for long narration. A private candidate WAV with that assumed
header was created for comparison, and its payload was verified byte-for-byte
against `audio.bin`; it is not provider-reported format evidence. No listening or
transcription comparison has been completed. Local ASR setup failed because the
shared `/tmp` filesystem exhausted available inodes; the newly created analysis
environment/cache were removed. Spoken-content completeness remains pending.

**Supported API provenance and next experiment:** inspection of the pinned SDK's
bytecode shows that `zzr` selects the matching Android voice and calls public
`TextToSpeech.speak()`. Its `zzl` listener forwards `onAudioAvailable()` bytes
directly and maps Android `onStart()` / `onDone()` to SDK statuses. It does not
override `onBeginSynthesis()`, so the SDK drops the public format callback.
This is static inspection of the existing dependency, not use of private APIs
in the application.

Android's public [UtteranceProgressListener documentation](https://developer.android.com/reference/android/speech/tts/UtteranceProgressListener)
states that `onBeginSynthesis()` provides rate/encoding/channels and that
`onAudioAvailable()` supplies the audio for both speaker and file requests.
The next bounded feasibility experiment should therefore:

1. Initialize an independently owned Google Android TTS connection and require one
   exact offline voice/locale match (`en-us-x-star02-local` / `en-US` for this
   capture); verify selection and fail rather than choose another voice.
2. Invoke public [TextToSpeech.synthesizeToFile()](https://developer.android.com/reference/android/speech/tts/TextToSpeech)
   on a private destination after an explicit user action. Record the real
   `onBeginSynthesis()` format, chunk timings/counts, acceptance/error/stop/DONE,
   selected voice, and resulting file format. Acceptance alone is not success.
3. Keep preview and experiment serialized, close/stop on cancellation or activity
   destruction, and retain failed/partial outcomes without logging input text.
4. Confirm on the phone that this request produces no speaker playback. Compare
   the saved speech with the complete known passage and the GenAI preview; repeat
   offline and with a longer passage only after the focused experiment succeeds.

At the time of this capture analysis, the experiment had not been implemented
or verified. The SDK wrapper itself has
no identified public playback toggle, and this capture does not resolve the
synthesis-only gate. Keep the TTS adapter deferred until the public alternative
is demonstrated with the intended voice.

### Public Android file-synthesis experiment — 0.1.6

**Test file synthesis** now runs the bounded alternative described above. It
uses public `TextToSpeech` on an independently owned Google connection, verifies
one exact offline voice/locale selection, and calls `synthesizeToFile()` with a
unique utterance ID and private destination. It does not call `speak()`, mute,
reroute audio, or play the result. A stale not-installed flag is recorded rather
than treated as proof of failure; the actual request determines the result.

Callbacks are filtered by utterance ID and passed through a bounded channel to
the serialized capture writer. Format metadata comes from `onBeginSynthesis()`;
supported PCM8/PCM16/float encoding, rate, channels, and frame alignment are
validated. Mid-request format changes are rejected. Synchronous acceptance alone,
missing format/DONE, empty callback audio, and an empty provider file cannot be
completed outcomes. The two-minute coroutine deadline, Stop, and activity
destruction stop/close the owned connection. Errors and cancellation retain
partial evidence. Blocking platform calls may finish after cooperative deadlines.

File-experiment metadata adds `source=android_synthesize_to_file`, exact
`platform_voice`, and `synthesis_file_bytes`. `audio.bin` remains the unmodified
callback data. The extra fixed `synthesis.wav` is the actual Android-produced
file and is included in text/ZIP exports when present; its length must match
metadata. Other files are excluded. **Save synthesized audio (.wav)** snapshots
the latest completed file experiment and uses a separate Android document picker;
it neither auto-plays the audio nor selects an older success after a newer preview
or failed capture. Both save flows retain only scoped cache filenames across
picker recreation and report destination-write failures without claiming success.

Hardware status remains **pending**. Android can fall back when binding an engine,
and a selected name is not acoustic identity verification. Follow the README's
0.1.6 steps: observe whether any speech plays during the request, export its text
bundle, then separately open the saved WAV to compare the entire default passage
and GenAI voice. Keep volume audible during the no-playback observation. Do not
run another preview before exporting, because export selects the latest capture.
Then repeat offline/longer/cancellation checks if the focused test succeeds.

Local 0.1.6 verification: focused experiment/capture/archive tests pass; all
64 JVM tests pass; assembleDebug and lintDebug pass. The final APK metadata
reports version 0.1.6 / code 7, application ID `org.genaitts.bridge`, and min SDK
26. Tests cover exact/missing/ambiguous/network/wrong-locale selection, stale
missing-data flags, selection/initialization rejection, error -9, missing/changing/
unsupported formats, frame alignment, incomplete output, provider Stop, deadline,
caller cancellation, provider/cleanup exceptions, actual reported stereo/float
format, and scoped provider-file export/snapshot cancellation. Lint has no errors;
remaining warnings concern dependency updates, backup rules, and a stream-close
warning on the document writer, whose output stream is enclosed in Kotlin `use`.
No Android device is connected; provider callbacks, no-playback behavior, acoustic
identity/completeness, and the new audio document-picker flow remain unverified.

## Device protocol

1. Record phone model, Android/build version, Google Speech Recognition & Synthesis
   version, app commit, voice, locale, and model installation state. Keep device
   serial numbers and personal data out of public reports.
2. Build/install the debug APK using the README. Query `en-US`; discover voices
   dynamically. The guide currently lists star02, star04, star05, star08, star11,
   star12, star13, and star16. Record actual results rather than assuming eight.
3. Select/download each voice online. Preview the same non-sensitive passage for
   each; note whether the SDK audibly plays speech. The application does not play
   captured chunks itself, so any preview playback comes from the SDK/service.
4. Repeat with a passage containing distinct beginning, middle, and ending markers.
   Export the capture, establish its format using supported provider information
   and/or independent analysis, then decode it and compare the entire passage.
   A DONE event only establishes SDK completion, not full chunk coverage.
5. Use timing events and independently established decoded duration to compare
   time-to-first-chunk, last chunk arrival, DONE, and playback duration. After the
   format is known, PCM duration is `bytes / (sampleRate * channels * bytesPerSample)`.
   The raw stream might have framing; do not apply that formula prematurely.
6. Start a sufficiently long preview and turn the screen off. Allow normal power
   behavior; do not add a wake lock or foreground service just to force a pass.
   Verify both spoken output and a complete capture after returning.
7. Install the desired voice first, turn airplane mode on, and separately ensure
   Wi-Fi/mobile data are off. Repeat a new passage and verify output/capture.
8. Stop a long preview. Confirm playback/chunks stop and metadata says cancelled;
   retry another voice to test recovery. Rotate/leave/recreate the activity and
   confirm its owned work does not leak. An activity can be destroyed in the
   background; this experiment is not a claim of reliable background narration.
9. Repeat with an unavailable model and interrupted download. Record errors and
   check no substitute voice is used. Re-query voices to refresh availability.
10. Resolve synthesis-only playback with a supported public API or provider
    guidance, and record the exact dependency/provider version and evidence.

The default passage is convenient for comparisons but too short for a meaningful
screen-off/pacing test. Extended capture is opt-in through the preview text;
there is no automated long-running or network-dependent test.

## Capture format and export

Each request creates `no_backup/captures/capture-<random>/` with:

- `audio.bin`: exact concatenation of emitted byte arrays, without a fabricated
  WAV header, resampling, muting, or app-side playback.
- `events.tsv`: `elapsed_ns`, `event`, and `bytes`. Event times are monotonic
  collector-arrival times; disk I/O, dispatch, and consumer backpressure can
  affect them. They are not internal model-inference timestamps.
  Version 0.1.1 records `PREFLIGHT_MODEL_AVAILABLE` before invoking synthesis so
  an eventual SDK error can be compared with the successful readiness check.
- `metadata.properties`: locale, voice, text length, byte/chunk totals, elapsed
  time, SDK version, and outcome. Audio format fields are explicitly unknown.

`completed` requires DONE plus nonempty output. `cancelled`, `sdk_error_<code>`,
`failed`, `storage_error`, and the default `interrupted` describe partial captures.
The files are flushed/closed on normal completion, exceptions, and coroutine
cancellation. Process death or exhausted storage can leave missing/truncated
metadata or buffered data; never treat such a capture as complete.

For phone-only export, use **Export capture → Save capture (.txt)** and attach
the saved text bundle, or choose **Share capture (.zip)** for ZIP-capable recipients.
For bulk export from a debuggable install, use `run-as` (requires device authorization):

```bash
mkdir -p /tmp/opencode/genai-tts-bridge/device-captures
adb shell run-as org.genaitts.bridge ls no_backup/captures
adb exec-out run-as org.genaitts.bridge tar -C no_backup -cf - captures \
  > /tmp/opencode/genai-tts-bridge/device-captures/captures.tar
tar -xf /tmp/opencode/genai-tts-bridge/device-captures/captures.tar \
  -C /tmp/opencode/genai-tts-bridge/device-captures
```

Captures contain spoken content. Use non-sensitive text for shareable experiments;
keep exports out of Git. There is no automatic source-capture pruning.
To remove captures without touching provider-managed voice models, clear this
app's storage in Android settings (also clears this app's other state).

## Exit decision

- Verified audio without playback: proceed with the normal TTS adapter.
- Verified supported playback toggle: disable playback and proceed.
- Mandatory playback: investigate supported alternatives; keep the gate open.
- Only usable direct playback: decide explicitly whether to pursue standalone
  reader integration instead.

Record the decision here with reproducible evidence before extracting
`GenAIBackend` or adding a service. After a pass, validate the synchronous adapter
with Android TTS preview, @Voice, file synthesis, cancellation, screen-off/offline
operation, and 30-minute narration as specified in the implementation checklist.
