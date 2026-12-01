# Milestone 0 — synthesis feasibility

## Current evidence

**Gate: PASSED for the public Android file-synthesis alternative on the tested
S25 Ultra. Shared-backend and TTS-adapter implementation may proceed.**

The 0.1.6 public Android file experiment now demonstrates synthesis without audible
playback for the tested voice on the S25 Ultra. Its provider-reported PCM format
matches the actual WAV, and callback audio is byte-identical to both the WAV payload
and the earlier SDK preview capture. The owner confirmed the saved passage is
complete. The follow-up file test also passed offline: the owner confirmed airplane
mode on, Wi-Fi/Bluetooth off, silent synthesis, and correct saved speech. A longer
3,942-character file test then passed with owner-observed screen locking, yielding
237.48 seconds of audio in 15.662 seconds. The subsequent Stop test produced an
honest cancelled partial capture without DONE, followed by a successful complete
repeat of the long passage. The owner subsequently reported that all eight voices
rendered correctly. Detailed capture/offline/screen-off/Stop/recovery evidence is
for star02; the other voices have owner-reported rendering evidence. Stop latency
is unmeasured. See the exit decision for the implementation boundary and remaining
integration checks.

Version **0.2.0 / code 10** now implements the first US-English Android TTS service
prototype using that path. The owner installed it and **confirmed basic text
rendering through @Voice**. Extended reader behavior remains under evaluation;
Android preview and reader Stop/rate/file/background behavior are not separately
confirmed by that initial report. See
the [reader prototype protocol](reader-prototype.md).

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
preview, offline SDK synthesis, and silent file synthesis on the S25 Ultra. Setup
failures, their reported resolution, and the verified captures are recorded below.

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
| All eight documented voices available/auditioned | Owner reported all voices rendered correctly after the remaining-seven-voice test instructions; individual captures not supplied |
| Selected GenAI voice preview | Device owner confirmed on S25 Ultra after selecting Google engine |
| Chunks contain full utterance | Owner confirmed complete saved passage; file PCM, all 59 callbacks, and prior SDK capture are byte-identical |
| Container / encoding / byte order | Raw signed PCM16 little-endian callbacks; provider writes a standard 44-byte-header PCM WAV |
| Channel count / sample rate | Provider callback and WAV independently agree: mono / 24 kHz for this file capture; identical PCM links it to the earlier SDK capture |
| Generation speed vs playback | File captures: 7.08 s audio in 2.194 s, 11.4 s in 2.998 s, and 237.48 s in 15.662 s for 3,942 characters; cold inference/caching and sustained workload behavior unknown |
| Supported playback-disable mechanism | No SDK toggle identified; public Android synthesizeToFile produced the same PCM without audible playback on the tested phone |
| Screen-off synthesis | Owner locked promptly during the 3,942-character file test and returned after about 60 s; silent request completed in 15.662 s, saved speech sounded correct. Deep sleep/ongoing narration untested |
| Airplane-mode synthesis after installation | SDK preview and public file synthesis confirmed for star02; file test used airplane mode on with Wi-Fi/Bluetooth off |
| Cancellation stops playback and chunk production | Stop test yielded outcome=cancelled, no DONE, and retained partial PCM/file; subsequent long request completed with known-good PCM. Provider post-cancel production and Stop latency uninstrumented |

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

At publication, hardware status was **pending**. Android can fall back when binding an engine,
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
No Android device was connected for these local checks. Subsequent owner-supplied
hardware evidence for callbacks, no-playback behavior, complete speech, and the
audio document-picker flow is recorded next.

### Verified file-synthesis capture — 0.1.6, 2026-11-28

The owner reported no audible speech during **Test file synthesis**, a displayed
format of 24 kHz / one channel / `pcm_s16le`, and a working exported WAV containing
the complete passage through “a church bell rang.” The supplied
`genai-tts-capture (1).txt` was read directly from the host's Downloads directory.
The decoded archive passed length, SHA-256, fixed-entry, and all ZIP CRC checks:

- Archive length: 526,480 bytes; SHA-256:
  `5dd588897d6ddcd618893dc91dab48882ea455fbc39656338080b541ab981ef8`.
- Entries: `audio.bin` (339,840 bytes), `events.tsv` (1,505 bytes),
  `metadata.properties` (414 bytes), `synthesis.wav` (339,884 bytes).
- Metadata: `source=android_synthesize_to_file`, `outcome=completed`, requested
  `en-us-x-star02` / `en-US`, exact selected `en-us-x-star02-local`, text length
  120, and 59 chunks. No missing-data flag, error, or Stop event was recorded.
- Provider callback: 24,000 Hz, one channel, `pcm_s16le`. All chunks are 5,760
  bytes, frame-aligned, and sum to both the declared byte count and `audio.bin`.
- WAV: consistent RIFF length, 16-byte PCM `fmt ` chunk, 339,840-byte `data`
  chunk, 16-bit mono / 24,000 Hz, with no extra chunks or trailing data. Its
  169,920 samples represent exactly 7.080 seconds.
- The WAV data is byte-for-byte identical to concatenated callbacks **and to the
  earlier SDK preview capture**, not merely similar in length or format. All three
  PCM payloads have SHA-256
  `b354c41d0c32e36a73404336039ef516f12dd326904a35ecfd464f09c6737eac`.

This equality links the supported file API to the actual earlier preview output,
which the owner identified as the intended GenAI voice. Together with the owner's
complete-WAV listening report, it also resolves completeness of that earlier
capture and its PCM interpretation for this passage. It is stronger evidence than
selected-voice metadata alone; no additional acoustic identity claim is inferred
for other voices or provider versions. The artifacts remain outside Git under
`/tmp/opencode/genai-tts-bridge/device-captures/5dd588897d6d/`.

Collector times, relative to file-capture creation:

| Event / interval | Seconds |
| --- | ---: |
| Exact voice selected | 0.280451 |
| Request accepted | 0.284665 |
| Provider format callback | 2.187417 |
| START | 2.187516 |
| First audio chunk | 2.188551 |
| Last audio chunk | 2.191986 |
| DONE | 2.192053 |
| Capture close / metadata elapsed | 2.194175 |
| Request accepted to DONE | 1.907388 |
| First to last audio chunk | 0.003435 |

Event timestamps are monotonic and precede metadata close. The median chunk
interval is 0.052448 ms. Unlike the SDK preview, this request delivered the entire
utterance in a short burst; including connection/selection/cleanup, 7.08 seconds
of audio took 2.194 seconds, about 3.23 audio-seconds per elapsed second. This
establishes faster-than-playback completion for this request, not cold model
throughput: the passage was repeated and the identical PCM could reflect provider
caching or deterministic synthesis. No cache behavior or internal inference time
is exposed. Repeat offline with fresh text before drawing general speed claims.

**Decision:** the selected-voice synthesis-only obstacle is resolved on this device
through public Android `synthesizeToFile()`, without muting or fabricated audio.
The ML Kit wrapper still has no identified playback toggle. A future backend must
use the demonstrated public alternative for silent synthesis rather than assume
SDK preview can be made silent. At this stage, the full Milestone 0 gate remained
open pending the later hardware checks. The new capture does not
record network state, app/device/provider versions, or screen state; 0.1.6 and the
phone association come from the test context, not independently encoded metadata.
This first capture did not establish offline file synthesis; the follow-up below
does. Screen-off, cancellation, all-voice, and long-narration checks remain open.

### Follow-up file capture — 169-character request

After the fresh-text offline test instructions, the owner reported that the saved
test file “sounded perfect” and supplied `genai-tts-capture (2).txt` through the
host's Downloads directory. Direct analysis verified:

- Archive length: 846,937 bytes; SHA-256:
  `ec3d1e52f492b65decac48410344d308349bdaa768e7adb5c467e16be786751f`.
  All four expected entries passed ZIP CRC checks: `audio.bin` (547,200 bytes),
  `events.tsv` (2,297 bytes), `metadata.properties` (414 bytes), and `synthesis.wav`
  (547,244 bytes).
- Completed public file experiment, exact `en-us-x-star02-local` / `en-US`,
  169-character request. That length matches the proposed new offline passage;
  metadata intentionally does not store text, so length alone does not identify it.
- Provider callback and actual PCM WAV agree on 24 kHz mono PCM16 little-endian.
  All 95 chunks are 5,760 bytes and their concatenation exactly matches the WAV's
  547,200-byte data chunk: 273,600 samples, or 11.400 seconds.
- PCM SHA-256:
  `6718ad5328666f40ee7aff29490cab80cbc2ab1f236deb7786659b31aedd797d`.
  This is a different payload from the earlier 120-character passage.
- Request accepted at 0.137064 s, first audio at 1.692532 s, last audio at
  2.995537 s, DONE at 2.995988 s, and capture close at 2.997695 s. Events are
  monotonic, with no recorded error or Stop. Request acceptance to DONE is
  2.858924 s; chunk delivery spans 1.303005 s.

The result provides a second complete-protocol capture with good owner-reported
audio and faster-than-playback delivery: 11.4 seconds of audio in 2.998 seconds
total, approximately 3.80 audio-seconds per elapsed second. It is not simply the
previous captured waveform being returned again. It still does not measure cold
inference or exclude provider caching of the new request. `ffprobe` independently
confirms the provider WAV format, duration, and size. Private artifacts are under
`/tmp/opencode/genai-tts-bridge/device-captures/ec3d1e52f492/`.

The owner subsequently explicitly confirmed silent synthesis with **airplane mode
on and Wi-Fi/Bluetooth off**, correcting an earlier typo that said airplane mode
was off. These are owner-observed conditions, not fields recovered from the bundle.
Together with the successful capture and good saved-audio report, this verifies
offline public file synthesis after installation for star02 on the tested S25
Ultra. It does not yet establish screen-off operation, cancellation, other voices,
or sustained narration.

### Longer screen-off file capture — 3,942-character request

The owner reported locking the screen as soon as possible after starting file
synthesis, checking after about 60 seconds, and finding success. No audio played
during synthesis, and the saved WAV was reported “perfect.” The larger
`genai-tts-capture (3).txt` was read directly from Downloads and verified:

- Archive length: 18,197,579 bytes; SHA-256:
  `caabe2dd598c56c30e1ab8094841002e96ec8acbdc1c34881bdd187e75473a3a`.
  All four expected entries passed CRC checks: `audio.bin` (11,399,040 bytes),
  `events.tsv` (44,287 bytes), `metadata.properties` (422 bytes), and
  `synthesis.wav` (11,399,084 bytes).
- Completed `android_synthesize_to_file` request, 3,942 characters, exact
  `en-us-x-star02-local` / `en-US`. All 1,979 chunks are 5,760 bytes and their
  sum matches the metadata and raw file. Events are monotonic; no error or Stop
  was recorded.
- Provider-reported and actual WAV format: 24 kHz, mono, PCM16 little-endian.
  The WAV has a standard 44-byte header and its complete data chunk exactly
  matches callback PCM: 5,699,520 samples, **237.480 seconds** (3 min 57.48 s).
  `ffprobe` independently confirms format, duration, and file size.
- PCM SHA-256:
  `7d0404e27970fd9fe7691da82fdb795f9abdcdfefba9d035fb93d482dbc4e2ef`.
  This is a different payload from both shorter file tests.

| Event / interval | Seconds |
| --- | ---: |
| Request accepted | 0.137793 |
| Provider format callback | 1.123140 |
| First audio chunk | 1.123205 |
| Last audio chunk | 15.658767 |
| DONE | 15.660344 |
| Capture close / metadata elapsed | 15.662082 |
| Request accepted to DONE | 15.522552 |
| First to last audio chunk | 14.535562 |

The request produced approximately 15.16 audio-seconds per elapsed second including
connection/selection/cleanup. This establishes faster-than-playback completion for
a substantially longer request; it is not an internal inference benchmark or proof
of cold-cache behavior. Private artifacts remain outside Git under
`/tmp/opencode/genai-tts-bridge/device-captures/caabe2dd598c/`.

**Screen-off result:** pass for this activity-owned file request based on the
owner's prompt lock, successful return, silent synthesis, good saved audio, and
consistent complete capture. Screen transitions are not instrumented in the bundle.
Synthesis actually completed about 15.66 seconds after starting, within the owner's
roughly 60-second locked interval; this is not 60 seconds of active generation or
deep-sleep/Doze verification. The preceding test established offline operation;
the owner did not separately restate network settings for this longer run. No
continuous background reader/service or 30-minute narration claim follows.

### Stop test — cancelled long file request

After the explicit Stop instructions, the owner reported performing the test and
supplied `genai-tts-capture (4).txt`. The archive passed size, SHA-256, fixed-entry,
and all ZIP CRC checks:

- Archive length: 16,267,971 bytes; SHA-256:
  `a3d58db00e23d0705c02bfc5d70fbd03c70f500b24a9038a3f2555be28a67ed2`.
- Entries: `audio.bin` (10,212,480 bytes), `events.tsv` (39,351 bytes),
  `metadata.properties` (422 bytes), and `synthesis.wav` (10,212,524 bytes).
- Metadata: **`outcome=cancelled`**, source `android_synthesize_to_file`, exact
  `en-us-x-star02-local` / `en-US`, text length 3,942, provider format 24 kHz mono
  PCM16 little-endian. All 1,773 chunks are 5,760 bytes, frame-aligned, and sum
  consistently to the metadata and raw file.
- Request accepted at 0.155805 s, first audio at 0.593902 s, last captured audio
  at 12.025122 s, capture close at 12.555269 s. Event times are monotonic. There
  is no DONE, error, or provider STOP event. Caller cancellation closes collection;
  a provider STOP callback is not required to reach the capture writer.
- Callback PCM contains 212.760 seconds of partial output. Its SHA-256 is
  `15ef2b9077eed86268034c1bdb43a4bdcebd0cf2f3054639ffe141357e388f22`.
  The provider file begins with 44 zero bytes instead of a finalized RIFF/WAV
  header; bytes after those 44 exactly match callback PCM. It is preserved as
  incomplete evidence, not a successful playable WAV. No replacement header was
  written and the capture was not relabelled completed.

This verifies app-side cancellation and retained consistent partial evidence on
the phone. Rapid generation explains why a stopped request can still contain
minutes of audio. There is no timestamp for the button tap or observation after
connection close, so the 12.555-second total is not Stop latency and cannot prove
the provider's internal work immediately ceased. The subsequent longer request
below verifies successful synthesis after the cancelled attempt. Private evidence is under
`/tmp/opencode/genai-tts-bridge/device-captures/a3d58db00e23/`.

### Recovery after Stop — completed long request

The owner reported synthesizing again after the Stop test and supplied
`genai-tts-capture (5).txt`; using the long passage instead of a short sentence
does not invalidate the recovery check. Direct analysis verified:

- Archive length: 18,197,725 bytes; SHA-256:
  `e8183aa546a2ad06c41030a3ef41e1d1402b7d09251000338af0af891a5235d0`.
  All four fixed entries passed CRC checks: `audio.bin` (11,399,040 bytes),
  `events.tsv` (44,591 bytes), `metadata.properties` (422 bytes), and
  `synthesis.wav` (11,399,084 bytes).
- **`outcome=completed`**, source `android_synthesize_to_file`, exact
  `en-us-x-star02-local` / `en-US`, 3,942 characters. All 1,979 chunks are 5,760
  bytes, their totals match metadata/file sizes, and timestamps are monotonic.
- Request accepted at 0.234329 s, first audio at 0.931946 s, last audio at
  18.203553 s, DONE at 18.207424 s, capture close at 18.210136 s. No error or
  Stop event was recorded. The complete 237.480-second audio was delivered in
  18.210 seconds total, about 13.04 audio-seconds per elapsed second.
- Provider callback and finalized RIFF/WAV agree on 24 kHz mono PCM16
  little-endian; `ffprobe` confirms format, duration, and size. The WAV payload
  exactly matches callbacks **and the earlier known-good full long capture**,
  SHA-256 `7d0404e27970fd9fe7691da82fdb795f9abdcdfefba9d035fb93d482dbc4e2ef`.
- The cancelled capture's PCM is an exact prefix of this complete result. The
  successful repeat adds the missing 1,186,560 bytes, or 24.720 seconds of audio.

This establishes successful file synthesis following the reported Stop sequence,
with full known-good speech rather than just an accepted request or partial file.
The bundle does not encode application-session/restart history, button-tap time,
network state, or screen state; sequence context comes from the owner's report.
No new listening comparison is needed to establish payload equality with the
previously owner-checked long WAV. Private evidence remains outside Git under
`/tmp/opencode/genai-tts-bridge/device-captures/e8183aa546a2/`.

### All-voice rendering report and gate completion

After instructions to audition the seven remaining discovered voices using a
short file-synthesis passage, the owner reported: “All voices rendered correctly
as far as I can tell.” In context this covers star02, star04, star05, star08,
star11, star12, star13, and star16. This is owner-reported rendering/listening
evidence, not individual machine-verified captures or an independent voice-identity
assessment. The star02 offline, screen-off, cancellation, recovery, format, and
payload-equivalence results must not be generalized to every voice without testing.

With that report, the Milestone 0 synthesis-feasibility questions are sufficiently
resolved to proceed using the demonstrated public Android alternative. The
device-specific decision is recorded below; service and reader integration remain
future work.

### Requested native speech-rate experiment — 0.1.7

The owner requested modest speed adjustment after the main gate passed. Inspection
of the pinned ML Kit `1.0.0-alpha1` public classes and the documented
[options builder](https://developers.google.com/android/reference/com/google/mlkit/genai/texttospeech/SpeechSynthesizerOptions.Builder)
and [request](https://developers.google.com/android/reference/com/google/mlkit/genai/texttospeech/SpeechSynthesizerRequest)
found no public speech-rate setting. The demonstrated Android path does expose
[setSpeechRate](https://developer.android.com/reference/android/speech/tts/TextToSpeech#setSpeechRate(float));
whether Google's GenAI voices honor it still requires hardware evidence.

Version 0.1.7 / code 8 adds a file-only requested-rate selector: 0.9×, 1.0×, and
1.2×, with an explicit 1.0× default. It is disabled during owned work/export and
restored across activity recreation. It does not affect SDK preview or persist a
default preference. The experiment records `requested_speech_rate`, validates a
finite multiplier in 0.5..2.0, selects the exact voice, requests the rate through
the public setter, then queues file synthesis only if accepted. Every connection
receives an explicit rate, including 1.0×; a rejected setter records
`speech_rate_rejected` rather than silently synthesizing at another rate.
`SPEECH_RATE_ACCEPTED_<rate>` is API-acceptance evidence, not an actual-rate claim.

PCM, reported sample rate, and provider WAV are preserved unmodified. Follow the
README comparison at 1.0×, 0.9×, and 1.2× using identical voice/text, exporting
each capture before another request. Play saved files at normal player speed;
compare their audio durations, complete speech, voice identity, pitch, and quality.
The earlier captures have no requested-rate field and are not a controlled 1.0×
baseline. Do not infer a speed change from synthesis elapsed time or setter success.
At publication, no device was connected locally and native speed control remained
unverified. Subsequent owner-supplied rate captures are analyzed below.

Local 0.1.7 verification: the focused experiment/capture suites pass (26 tests),
all 69 JVM tests pass, and assembleDebug/lintDebug pass. New coverage verifies
explicit 0.9×/1.0×/1.2× requests before queuing, requested-rate evidence without
modified PCM, invalid/nonfinite/out-of-range values, setter rejection without
fallback, setter exceptions without private messages, and cancellation during
the rate request. SDK-only captures omit the field. APK inspection confirms
0.1.7 / code 8 and minimum/target API 26/35. Lint has no errors; existing warnings
concern pinned dependencies, backup rules, and the document writer's stream-close
analysis. These local checks did not verify the selector's real-device behavior
or GenAI rate effects; picker/recreation testing remains separate from the
subsequent audio comparison.

### Verified rate comparison — star02

The owner reported that the speed test appeared to work and that 1.2× sounded
faster than 0.9×, then supplied three captures in Downloads. They were identified
by **metadata rate**, not filename/order. All passed declared length, SHA-256,
fixed-entry, and ZIP CRC checks:

| Capture | Requested rate | Archive bytes | Archive SHA-256 |
| --- | --- | ---: | --- |
| `genai-tts-capture (6).txt` | 1.2× | 433,469 | `fac7541ea16529c6cde2c6a5852c59061cac8fcad10432fa9ac59c1f66952a60` |
| `genai-tts-capture (7).txt` | 0.9× | 553,620 | `cff9daac1ceafe023fb2db34cc3ebdbe2d1f610e2363a8c39052d3bcab22576d` |
| `genai-tts-capture (8).txt` | 1.0× | 526,524 | `eb52ebfe30d76251426a3c6047113bbd20088547a3ffd7fd5b0bbe59793b52a7` |

Every request completed with DONE, no recorded errors, exact
`en-us-x-star02-local` / `en-US`, text length 120, and matching provider/WAV format
24 kHz mono PCM16 little-endian. Every WAV has a valid 44-byte RIFF/PCM header
with a data payload exactly matching concatenated callbacks. Event times are
monotonic, and the rate-accepted event precedes request acceptance in each case.

| Requested rate | PCM bytes | Samples | Audio duration (s) | Change from 1.0× duration | Total request elapsed (s) |
| --- | ---: | ---: | ---: | ---: | ---: |
| 0.9× | 356,492 | 178,246 | 7.426917 | +4.90% | 1.408713 |
| 1.0× | 339,840 | 169,920 | 7.080000 | baseline | 1.243698 |
| 1.2× | 276,606 | 138,303 | 5.762625 | −18.61% | 2.977785 |

The 1.0× PCM is byte-identical to the earlier owner-checked short preview/file
captures, SHA-256
`b354c41d0c32e36a73404336039ef516f12dd326904a35ecfd464f09c6737eac`.
The 0.9× PCM SHA-256 is
`b126ca106c8e039a47bd0a7d322b5255687a7c01e30c1bab0c905c7546849863`;
1.2× is `a63caa00a59e81a690159d9e787a455f31a32e351c75e0e29b0c3520a3e8b49e`.
The nondefault captures each have 61 variable-sized, frame-aligned chunks;
the baseline has 59 fixed 5,760-byte chunks. A service must not assume the
feasibility capture's original chunk size is fixed.

**Result:** the public native-rate request has a measurable audio-duration effect
for star02 at 0.9× and 1.2× on the tested phone, corroborating the owner's listening
report. It is not just a shorter or longer synthesis wait: 1.2× took the longest
to generate but produced the shortest audio. Scaling is not exactly reciprocal,
especially at 0.9×. Full-content/pitch preservation was not independently
transcribed/measured at each rate; no other-voice, broader-range, or maximum-rate
claim follows. Private evidence remains outside Git in the corresponding
archive-hash directories beneath `/tmp/opencode/genai-tts-bridge/device-captures/`.

**Documented bounds:** Android's `setSpeechRate()` documentation describes 1.0 as
normal, 0.5 as half speed, and 2.0 as twice speed; it specifies no upper bound.
The current ML Kit GenAI guide exposes no rate setting or supported maximum.
The original experiment's three UI choices and its internal 0.5..2.0 validation range
are application choices, not documented Google provider limits. Higher rates
require separate tests for effect, intelligibility, completeness, and rejection
or clamping before advertising a supported range.

### Expanded requested-rate comparison — 0.1.8

The owner requested a follow-up comparison at 1.4×, 1.6×, and 2.0× after the
verified 0.9×/1.0×/1.2× results. Version 0.1.8 / code 9 adds those three choices
while retaining the earlier choices and explicit 1.0× default. The existing
0.5..2.0 request-validation bound, setter rejection behavior, requested-rate
metadata, accepted-rate events, serialization, and unmodified PCM/WAV capture
continue to apply. No audio processing or inferred effective-rate field is added.

Use a fresh 1.0× baseline and the same star02/default passage at 1.4×, 1.6×, and
2.0×. Export each capture and WAV before the next request, including failure
captures if a rate is rejected. Listen at normal player speed for intelligibility,
complete text, pitch, and quality; compare actual durations for continued changes
or apparent saturation. At publication, no local Android device was connected and
effects above 1.2× were unverified. Subsequent supplied captures are analyzed below;
2.0× is not a documented Google provider maximum.

Local 0.1.8 verification: all 22 focused file-experiment tests pass, including the
existing request-order/metadata/unchanged-PCM comparison expanded to all six rate
choices and the inclusive 2.0× boundary. All 69 JVM tests, assembleDebug, and
lintDebug pass; lint has no errors and the same seven existing warnings. APK
metadata confirms 0.1.8 / code 9. These local checks did not establish hardware effects.

### Verified higher-rate comparison — star02

The owner reported that the expanded comparison worked and supplied three new
captures in Downloads. Metadata identifies requested 1.4×, 1.6×, and 2.0×. No new
1.0× capture was supplied in this batch; ratios below use the earlier controlled
1.0× capture (`eb52ebfe30d7…`, 7.080 seconds), not a new baseline or synthesis time.

All three bundles passed declared length, SHA-256, fixed-entry, and ZIP CRC checks:

| Capture | Requested rate | Archive bytes | Archive SHA-256 |
| --- | --- | ---: | --- |
| `genai-tts-capture (9).txt` | 1.4× | 372,855 | `e06005d0ee05fec2dec64a6492f08e976fb8f2d58fc0f28d11ff84ecee1f26ce` |
| `genai-tts-capture (10).txt` | 1.6× | 328,773 | `55a074527c61394ee8ba9eb512b47d23ec85bb64da24694733d56b665c993225` |
| `genai-tts-capture (11).txt` | 2.0× | 268,348 | `92457625a74ae99601a2b929e330499f707101deb160bafe246d5d355f8b9d9e` |

Every request completed with DONE, no recorded errors, exact
`en-us-x-star02-local` / `en-US`, text length 120, and 24 kHz mono PCM16
little-endian provider/WAV format. Each has 61 variable-sized, frame-aligned
chunks with consistent counts/totals, a valid 44-byte RIFF/PCM header, and WAV
data exactly matching callback PCM. Events are monotonic; exact voice selection
and rate acceptance precede request acceptance. Independent `ffprobe` inspection
agrees with the parsed WAV formats, durations, and sizes.

| Requested rate | PCM bytes | Samples | Audio duration (s) | Pace vs earlier 1.0× | Total request elapsed (s) |
| --- | ---: | ---: | ---: | ---: | ---: |
| 1.4× | 236,644 | 118,322 | 4.930083 | 1.436× | 2.501210 |
| 1.6× | 207,684 | 103,842 | 4.326750 | 1.636× | 1.192772 |
| 2.0× | 167,422 | 83,711 | 3.487958 | 2.030× | 1.257765 |

PCM SHA-256 values are
`fc8cb03b1be6d9cfe60a8230e344cb90957fce498e8e6028362adf4e79fe4a7e`
(1.4×), `5a4a9b64a4a1360555b3d92b509d7b2a63a1328d5054d947da13b7f50a978913`
(1.6×), and `ac0d536d146a6b9a74605c2b0f40c691e4a71eed53cecc2fd9d8d7e27d6f9354`
(2.0×). Private artifacts remain outside Git beneath the corresponding archive-hash
directories in `/tmp/opencode/genai-tts-bridge/device-captures/`.

**Result:** progressively shorter audio plus the owner's successful listening
report support a working rate effect at all six offered settings from 0.9× to
2.0× for star02 on this phone. There is no observed duration plateau through the
tested 2.0× request, which produces roughly half the earlier normal-duration
audio. This establishes a useful tested setting, not a provider maximum, continuous
range guarantee, exact scaling, or all-voice coverage. Full text and pitch/quality
were not independently transcribed/measured. The new bundle metadata does not
encode app/provider versions, network state, or screen state; this batch's
association with the 0.1.8 test protocol comes from the owner's report.

### First Android reader-service prototype — 0.2.0

The owner requested a prototype usable from @Voice after the gate and speech-rate
experiments. Version 0.2.0 registers `GenAITtsService` and engine settings metadata,
provides check-data/sample-text responders and an install-data settings route, and
adds explicit private persistence of the chosen en-US default voice/locale.

The reader backend discovers Google's live offline US `star` descriptors without
hard-coding the eight identifiers or invoking SDK preview/model downloads. It
reuses the exact voice/rate preparation used by activity file captures, then
streams provider format/audio/status through a synchronous adapter. Every Android
callback remains on the original synthesis thread, with frame-aligned buffers
bounded by `maxBufferSize`. Completion requires actual format, nonempty PCM, DONE,
and successful provider cleanup; callback rejection, errors, timeout, unsupported
input, and Stop cannot be relabelled successful. Android owns playback/queueing.

Reader rate 50..200% is forwarded to native `setSpeechRate()`; other rates and
non-normal pitch fail explicitly rather than being silently clamped/ignored.
The service owns independent connections, so closing settings cannot close an
active reader connection. The owned public TextToSpeech client's fallback default
is pinned to Google, and a context wrapper additionally refuses implicit/non-Google
direct binds. Modern Android manager-mediated sessions bypass Context.bindService,
so the context guard alone is insufficient. The pinned default prevents a fallback
into this bridge; no system preference is changed. There is still no public query
for the actual connected engine's identity. Exact offline GenAI voice validation
remains mandatory. The independent diagnostic probe uses the same protections and
reports the real system default through public Settings.Secure; diagnostic report
version 3 distinguishes these protections from the earlier constructor-only risk.
This distinction was checked against AOSP's public
[TextToSpeech framework source](https://github.com/aosp-mirror/platform_frameworks_base/blob/master/core/java/android/speech/tts/TextToSpeech.java)
(`initTts`, `DirectConnection`, and `SystemConnection`); real-device default-engine
switching remains part of the first prototype test.

Reader requests never create feasibility captures or persist/log text. A scoped
private transient provider WAV is deleted after success/error/cancellation, and
only `reader-*.wav` orphans are removed at service startup after process death.
The prototype uses per-operation connections rather than a long-lived provider
client; startup overhead is accepted for this first ownership-correct integration.
No wake lock or foreground-service change is used to claim background reliability.

At prototype publication, the prior file/audio/device results covered the explicit
activity tests only. Android TTS preview, @Voice selection/playback/rate/Stop, reader file output,
screen-off/offline queue behavior, audio interruption, and 30-minute narration
remain unverified. Follow `docs/reader-prototype.md`; exporting an old activity
capture does not provide evidence for a service request.

Local verification: all **93 JVM tests** pass across nine suites, including 24 new
backend/reader tests. The 53-test affected-subsystem run also passes. Tests cover
callback calling-thread ownership across dispatched provider work, every PCM byte,
mono/stereo frame/buffer alignment, invalid/changed/missing format, incomplete
streams, callback rejection, exact/default/missing voice resolution, language and
rate/pitch validation, provider/storage errors, timeout and concurrent Stop/recovery,
overlapping/closed requests, Google-only binding destination rules, independent
connections, cancellation cleanup, empty files, and scoped orphan deletion.
assembleDebug and lintDebug pass. Lint has no errors: seven existing warnings
remain, plus ExportedService for the intentionally public standard TTS binding
needed by ordinary reader apps. No signature binding permission is added that
would prevent those clients from connecting. APK inspection confirms 0.2.0 /
code 10, min/target 26/35, the exported TTS service and settings XML, and all three
voice-data/sample/install actions. No real Android/@Voice runtime test ran locally.

### First @Voice integration report — 0.2.0

The owner installed the published 0.2.0 APK and confirmed that text could be
rendered through @Voice, with a longer-use report to follow. This establishes an
owner-observed basic end-to-end reader integration pass on the existing test phone.
No new capture, specific voice/rate, Android preview result, or detailed reader
behavior was supplied, so the result does not close the separate Stop/recovery,
reader file-output, queue/interruption, screen-off/offline, all-voice/rate, or
30-minute narration checks. Possible edge cases were mentioned generally; no
specific defect or reproduction had been reported at that point.

### Reported equation-narration omission and reader stall — investigating

During subsequent @Voice use, the owner supplied a specific equation-narration
passage and a heard-output comparison. Repeated mathematical clauses were omitted
or repeated with an audible jump; @Voice also appeared not to advance to the next
sentence. The owner reported this across all voices and speeds tried. The supplied
reader text/transcripts are intentionally not copied into the repository or logs.
Initially, no direct-file reproduction or terminal-event evidence had been supplied.

Source tracing finds no equation parser, replacement rule, or text chunker in the
bridge: the service takes the incoming CharSequence's plain string, and the backend
passes that string to public Google `synthesizeToFile()`. This does not establish
what text @Voice sent, nor guarantee that provider speech includes every word.
DONE/nonempty PCM remains a protocol-completion check, not semantic verification.
At that stage, provider/model omission, reader preprocessing/boundaries, and a
separate completion/error/queue issue were distinguishable hypotheses.

The first hardware comparison needs no new APK: in 0.2.0, select star02/en-US at
requested 1.0×, paste the exact supplied passage into the bridge's input, and run
**Test file synthesis**. Preserve punctuation and the trailing comma for the initial
reproduction. Save its `.txt` bundle and WAV before another request; listen for the
same omitted sections and report the on-screen terminal result. If it fails, export
the partial/failure capture as well. This bypasses @Voice and the service's Android
playback callback adapter while retaining the same exact-voice/rate preparation
and Google provider call. The comparison can reveal whether skipped words are
already in the provider file and whether that request actually emitted DONE/error.

Separately report whether the @Voice stall persists indefinitely, eventually
recovers, or displays an error. Do not infer a service terminal event from an old
activity capture or assume a model omission explains the queue stall. If direct
output is complete or the reader-only stall remains unresolved, add targeted
text-free service terminal/progress diagnostics rather than automatically saving
book text/audio or prematurely changing narration text/chunking.

The owner subsequently reproduced the same missing speech in the app's directly
saved WAV, reported a successful save, and supplied `genai-tts-capture (12).txt`.
The archive was read from Downloads and passed declared length, SHA-256, fixed-entry,
and all ZIP CRC checks:

- Archive: 2,035,096 bytes; SHA-256
  `bdd3e5014282fba3c3136747e91fcd15bee550ca74edb40d20fef79fb9529d87`.
- Entries: `audio.bin` (1,296,000 bytes), `events.tsv` (5,076 bytes),
  `metadata.properties` (443 bytes), `synthesis.wav` (1,296,044 bytes).
- Request: 507 characters, exact star02 / en-US, requested rate 1.0×,
  `source=android_synthesize_to_file`, **`outcome=completed`**.
- Actual callback/WAV format: 24 kHz mono PCM16 little-endian; 648,000 samples,
  exactly **27.000 seconds**. All 225 chunks are 5,760 bytes, frame-aligned, and
  their totals match metadata and the raw file. The valid RIFF/WAV data chunk is
  byte-for-byte identical to callback PCM, SHA-256
  `f1d9c16fd47f86d50e300df14c45fea41734fdcf67ec3953470867205472946b`.
  Independent `ffprobe` inspection agrees on duration/format/size.
- Request accepted at 0.120194 s, first audio at 0.506644 s, last audio at
  1.697092 s, **DONE at 1.698452 s**, close at 1.699710 s. Events are monotonic
  with no recorded error, Stop, or timeout. All three format observations agree.

**Omission result:** reproduced in the provider-written file, bypassing @Voice and
the service playback adapter, while Google reported normal completion. This rules
out @Voice or bridge playback forwarding as the sole origin of the reported
omission. It localizes the fault to the Google synthesis/provider/model path for
this input; it does not distinguish provider text normalization from model
generation. Spoken-content evidence is the owner's direct WAV listening report,
not an independent transcription. No bridge parsing/byte-loss fix is justified by
this capture. The private evidence remains outside Git under
`/tmp/opencode/genai-tts-bridge/device-captures/bdd3e5014282/`.

**Reader progression remains separate:** the owner says @Voice stays stopped until
manual phrase navigation, then stops again after the next phrase, and suspects an
accidental one-at-a-time mode. The direct request's successful DONE is not evidence
that a reader request delivered its own terminal callback. Next, use ordinary
three-sentence text and the main Play control, comparing the bridge with standard
Google TTS under the same reader settings if needed. Pausing with both engines
would support reader state/settings; bridge-only pausing calls for service terminal
diagnostics. No particular @Voice option name or setting change was assumed.

### Reader ERROR_SERVICE follow-up and diagnostic build — 0.2.1

The owner opened a plain three-sentence text file in @Voice and confirmed that
all sentences advanced normally with the bridge. Retrying the equation in the
reader eventually produced `UtteranceProgressListener.onError`, Android error
**`-4` / `ERROR_SERVICE`**, for this bridge and en_US. The estimated wait was
roughly 30–60 seconds; no request-start timing was supplied. This establishes a
reader engine error, rather than a general one-at-a-time playback mode. It does
not identify whether the failing request was the equation itself or a later
queued request. The caller's opaque utterance identifier is not copied here.

In 0.2.0, error -4 could come from an unavailable/slow catalog, the adapter's
deadline, a concurrent/closed request, or a native provider-reported -4. The
direct-file equation capture's normal DONE does not distinguish these reader
paths. The reported episode's cause remains **unproven pending reader trace**.

Review identified a separate reachable deadline defect: the adapter's two-minute
wall-clock timeout covered Android output callbacks as well as provider work.
Android intentionally blocks audioAvailable when queued audio exceeds its playback
buffer budget; see AOSP
[SynthesisPlaybackQueueItem.put](https://github.com/aosp-mirror/platform_frameworks_base/blob/master/core/java/android/speech/tts/SynthesisPlaybackQueueItem.java).
A valid long utterance can therefore consume the deadline at playback pace and
fail despite fast, complete provider generation. That defect is independently
actionable; neither the owner's timing estimate nor the short direct-file capture
proves it caused this particular equation failure.

Version 0.2.1 / code 11 uses a bounded eight-event IO producer and keeps all output
callbacks on the original synthesis thread. A cumulative two-minute budget covers
catalog/provider-channel/cleanup waits only; Android start/audio/done call time is
excluded. Producer cleanup and protocol validity still precede successful
callback.done. Supervisor isolation preserves an observed provider error's identity even
when producer termination also fails. Stop still cancels owned work, and genuine
provider failures are not converted into success or skipped narration. Buffering
remains bounded and can still propagate backpressure; this is not full-file
pre-generation or a claim that all provider backpressure issues are eliminated.

The service now records up to eight requests in a same-process ReaderTraceStore,
with fixed reason/stage enums, text lengths, canonical voices, rate/pitch and
language-support metadata, sanitized reported format, byte/chunk totals, provider
DONE/producer-end times, Android done acceptance, output-callback time and
provider-wait time. It never stores reader text/audio, text hashes, caller IDs,
arbitrary status/voice strings or exception messages; no file/log/network sink
exists. Late updates for evicted records are ignored. A synchronized snapshot can
be copied while synthesis is active, without querying or interrupting Google.

**Copy diagnostics** now offers **Reader request trace (no provider query)** and
the existing **Provider / version / voice report**. The former emits
`GENAI_TTS_READER_TRACE_V1` only after an explicit clipboard action. It can
distinguish CATALOG_TIMEOUT, CATALOG_UNAVAILABLE, PROVIDER_TIMEOUT, PROVIDER_ERROR,
CONCURRENT_REQUEST, SERVICE_CLOSED and output rejection even when Android's final
code is the same. Provider DONE, producer-flow completion and callback.done
acceptance are separate fields, not interchangeable success claims.

Phone protocol: retry ordinary text and the original equation with star02/1.0×,
normal pitch. Immediately after the error (or successful completion), copy the
reader trace before repeated retries or process restart. No new activity audio
capture is required for this reader-path question. The known provider omission
remains reproducible and is **not fixed**; clause-sized synthesis is a future
workaround experiment, not an implemented text rewrite or automatic fallback.

Local 0.2.1 verification: all 31 focused backend/reader/trace tests and all **100
JVM tests** across ten suites pass, with no test stdout/stderr. Regression coverage
includes a 650 ms blocking output call with a 500 ms provider-wait budget and
asynchronous cleanup after DONE; it still completes on the original calling
thread. Other coverage distinguishes four -4 sources, preserves an observed
native error before a later incomplete-stream failure, enforces a cumulative
wait budget, retains Stop/recovery/frame/buffer/error contracts, checks bounded
concurrent trace counters and eviction, and rejects request/status/format/exception
text from diagnostics. Provider failures travel as private typed values so they
are not left to an uncaught producer-coroutine logger during cancellation races.
assembleDebug and lintDebug pass with no lint errors and the same eight existing
warnings. APK metadata confirms 0.2.1 / code 11. The new phone reproduction and
actual cause of the reported reader error remain pending.

### Supplied reader trace and generation-before-playback experiment — 0.2.2

The owner supplied a 0.2.1 process-memory trace with ten requests counted and the
latest eight retained (3–10), all star02, en-US supported, rate 126%, pitch 100%.
The owner clarified that the equation eventually retried and advanced without an
error popup. The trace contains three SUCCESS results (3, 5, 6), with accepted
Android done callbacks. The other retained requests ended STOPPED with an explicit
service Stop request. No retained request ended ERROR_SERVICE/-4.

Notable metadata (no source text or caller IDs retained here):

| Request | Text length | Result | Provider / forwarded bytes | Elapsed | Evidence |
| --- | ---: | --- | ---: | ---: | --- |
| 4 | 507 | STOPPED | 928,108 / 928,108 | 133.131 s | Last WAIT_PROVIDER lasted 114.164 s; no provider DONE/error/STOP before explicit Stop; provider-wait total 114.705 s, output calls 18.402 s |
| 5 | 507 | SUCCESS | 918,314 / 918,314 | 18.806 s | Provider DONE 17.965 s, flow closed 18.030 s, Android done accepted; output calls 18.222 s |
| 6 | 89 | SUCCESS | 311,442 / 311,442 | 6.579 s | Provider DONE 5.738 s; Android done accepted |
| 9 | 507 | STOPPED | 503,814 / 503,814 | 47.048 s | Last WAIT_PROVIDER lasted 36.941 s; no DONE/error; explicit Stop |

Request 3 (32 characters) also succeeded. Requests 7/8/10 stopped during output,
with more provider bytes than forwarded bytes, consistent with bounded prefetch.
The 4→5→6 sequence and owner report are consistent with reader cancellation/retry
and advancement, but length alone cannot establish identical text or prove that
@Voice rather than user navigation initiated Stop. The original -4 remains
unexplained. Protocol completion does not repair the separately reproduced omitted
words in direct provider output.

The eight-event producer in 0.2.1 still propagates playback backpressure. That
observation motivates, but does not prove the cause of, the next controlled change.
Version **0.2.2 / code 12** drains exact callback PCM to a private capped 64 MiB
`reader-buffer-*.pcm` spool. Provider format, nonempty frame-aligned PCM, DONE and
normal flow/connection cleanup must finish before any Android start/audio callback.
It then replays unchanged PCM on the original thread, at most min(maxBufferSize,
8192) bytes rounded down to full frames. This separates generation from playback
pacing, at the cost of generation delay before first sound and temporary disk use
for both provider WAV and PCM spool. Incomplete generation is never played as a
prefix. Storage/cap/length failures remain errors; successful done requires spool
closure/deletion. Process-death WAV/PCM orphans are scoped to startup cleanup.

Review of Android callback behavior also identified a pre-start error-finalization
requirement: error(code) records status, while done() dispatches it when there is
no playback queue item. The service now calls error then done for unfinished failed
requests, never start/dummy PCM. Explicit caller Stop remains framework-owned; an
unsolicited provider Stop/cancellation maps to a synthesis error instead of silently
abandoning the caller. See AOSP
[PlaybackSynthesisCallback](https://github.com/aosp-mirror/platform_frameworks_base/blob/master/core/java/android/speech/tts/PlaybackSynthesisCallback.java).

The trace adds `buffered_bytes`, `output_start_ms`, BUFFER_WRITE and BUFFER_READ.
Output start records an attempt, not callback acceptance. Separate nonexported
**About** and **Reader Log** activities show installed version/build metadata and
selectable bounded entries with Refresh/Copy, respectively. Neither binds a TTS
engine; diagnostic view state is not persisted. Phone navigation and runtime
error delivery remain unverified locally.

The reported update-install problem is independently confirmed: published 0.2.0
and 0.2.1 APKs have different public signing certificates. The previous fresh-runner
debug-key workflow explains their incompatibility. Approved persistent private test
signing is now configured for trusted push-to-main artifacts, with exact fingerprint
verification and no secret supplied to PR builds; see [signing and migration](test-signing.md).
A one-time uninstall is required to move from those old certificates. Future
same-key, increasing-version updates still need the owner's phone confirmation.

Focused verification: **46 tests** across backend, reader, PCM spool, trace and
Android error-finalization suites pass. Coverage includes exact bounded replay,
completion/cleanup before playback, no partial playback, cap failure/recovery,
truncated/appended storage, concurrent Stop, spontaneous provider cancellation,
error/done delivery before start, and no double terminal callback. All **115 JVM
tests across twelve suites**, assembleDebug and lintDebug pass; test stdout/stderr
is empty. After fixing new UI-only lint findings, the final report has zero errors
and three existing warnings (intentional public TTS service, backup-rule advice,
and the document-output-stream analysis). APK inspection confirms 0.2.2 / code 12,
API 26/35, both nonexported activities and the persistent signer. The exact CI
signing shell block was exercised against the old ephemeral-signed 0.2.1 APK: it
re-signed successfully with the pinned certificate; missing/malformed secrets and
a mismatched expected fingerprint failed, deleting temporary keys on each path.
At that local-verification point no remote run had been performed. Publication then
passed [Actions run 46671271121](https://github.com/krafczyk/genai-tts-bridge/actions/runs/46671271121),
and the downloaded APK's 0.2.2 identity and persistent certificate were verified.
No phone is connected locally; the owner's subsequent report is recorded below.

### Owner follow-up, resource release and lower-latency experiment — 0.2.3

After installing 0.2.2, the owner reported that it is no longer failing as before,
but still has the same speech-content errors and a long startup wait. This supports
an owner-observed improvement for the tested use; no new trace, sustained-duration
check or proof of the original stall's cause was supplied. The independent provider
omission remains unresolved.

The owner also suspects high GPU battery use and requested explicit unloading.
No battery/GPU measurement or idle-drain reproduction has been supplied. Inspection
of the pinned SDK public classes and the published
[SpeechSynthesizer API](https://developers.google.com/android/reference/com/google/mlkit/genai/texttospeech/SpeechSynthesizer)
and [options](https://developers.google.com/android/reference/com/google/mlkit/genai/texttospeech/SpeechSynthesizerOptions.Builder)
finds stop/close, but no GPU-unload or accelerator selection command. Android's
public [TextToSpeech shutdown](https://developer.android.com/reference/android/speech/tts/TextToSpeech#shutdown())
releases a client connection; it does not promise shared provider-model eviction.
Resident model memory alone does not establish ongoing GPU work or idle power use.

The service already closes each Google connection after generation. The activity
previously eagerly opened and retained its SDK client until destruction. Version
**0.2.3 / code 13** creates that client only for explicit provider work and closes
it after every owned operation. Engine controls adds persistent suspension: cancel
owned work, close clients during cleanup and reject new catalog/synthesis connections
until explicit enablement. It does not delete models, kill Google's shared process,
or promise GPU unload/battery savings. Enabling and opening settings alone do not
bind a speech client. Real idle-power and lifecycle behavior needs phone observation.

For latency, a separate IO producer drains callback PCM into a capped growing private
file independently of Android playback. Short synchronized file reads/writes never
hold their lock across output callbacks. Conflated progress signals carry metadata,
not audio, so a blocked Android consumer cannot fill an audio-event queue back to
Google. Startup choices are Immediate, 250 ms (default), 1 s, 3 s of generated audio,
or Full generation (0.2.2 behavior). Short requests flush on successful completion.
The provider has an independent catalog-plus-generation deadline, while playback
time is excluded. All successful modes require format/frame validity, nonempty
PCM, DONE, normal cleanup, byte-exact replay and spool deletion before accepted done.
Early streaming may play a prefix before a late error and may underrun; those are
honest failures/gaps, not successful truncation or automatic text/mode substitution.
Immediate still uses the temporary spool and cannot eliminate provider first-chunk
latency. This is a lower-latency hypothesis to test, not a hardware-verified fix.

All **57 focused tests** pass for independent production/closure during a blocked Android
callback, startup thresholds, short completion, streaming late error/cancellation,
suspension admission and lazy-client creation/release/failure. The full **126 JVM
tests across thirteen suites**, assembleDebug and lintDebug pass with empty test
stdout/stderr. Lint has zero errors and the same three existing warnings. The local
APK retains the persistent signing certificate for in-place updates from 0.2.2.
No local phone is connected; neither streaming behavior nor battery/GPU effects
have been device-verified. See the
[Engine controls protocol](reader-prototype.md#engine-controls-and-startup-buffering--023).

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
  time, SDK version, source, and outcome. SDK preview format fields remain unknown;
  file experiments record the actual provider format, selected platform voice,
  and provider-file length. Version 0.1.7 adds the requested file speech-rate
  multiplier; it is not a measured effective speech rate and is absent from SDK
  preview and older captures.
- `synthesis.wav`: for file experiments only, the provider-written file. It is
  independently compared against callback bytes during capture analysis.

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

**PASS: proceed with a normal Android TTS adapter backed by public Google Android
`TextToSpeech.synthesizeToFile()` and its format/PCM callbacks.** This is a
device/provider-specific feasibility pass for the tested 0.1.6 application on the
S25 Ultra, not a release-readiness or general device-support claim.

The evidence chain is:

1. Silent file synthesis returned a complete owner-checked passage. Actual WAV
   PCM exactly equals its callbacks and the earlier intended GenAI SDK preview.
2. Provider callbacks and the WAV agree on 24 kHz mono PCM16 little-endian for the
   analyzed voice. Long requests complete faster than playback; generation need
   not be paced by audible output.
3. The owner confirmed offline synthesis after installation and successful
   promptly-screen-locked synthesis. Stop preserved cancelled partial output and
   a subsequent request recovered the complete known-good long waveform.
4. The owner reported correct rendering for all eight voices.

Keep ML Kit for model discovery/status/downloads as needed, but do not build silent
service synthesis on its preview `speak()` wrapper: no public playback toggle was
found. The future backend must explicitly request the Google engine rather than
the system default, retain exact voice/locale selection, forward actual provider
format and frame-aligned PCM, and own cancellation/cleanup independently of the
settings activity. Never route the bridge back into itself when it becomes the
default engine, mute internal playback, or fabricate output.

The adapter still needs its own verification of synchronous callback threading,
queue/error/Stop behavior, unavailable models, interruption/recovery, Android TTS
preview, @Voice, file requests, screen-off/offline reading, and 30-minute narration.
Deep sleep/Doze, precise Stop latency, cold inference/cache behavior, other devices,
and per-voice offline/screen-off coverage are not established by this gate pass.

Decision rubric retained for future provider/device investigations:

- Verified audio without playback: proceed with the normal TTS adapter.
- Verified supported playback toggle: disable playback and proceed.
- Mandatory playback: investigate supported alternatives; keep the gate open.
- Only usable direct playback: decide explicitly whether to pursue standalone
  reader integration instead.

Record each decision here with reproducible evidence before extracting
`GenAIBackend` or adding a service. After a pass, validate the synchronous adapter
with Android TTS preview, @Voice, file synthesis, cancellation, screen-off/offline
operation, and 30-minute narration as specified in the implementation checklist.
