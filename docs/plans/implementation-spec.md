# GenAI TTS Bridge — implementation spec v2

This is the adopted project specification supplied at project creation. Checkboxes
track verified work rather than expected behavior. The initial implementation is
limited by the Milestone 0 gate below.

## Objective

Build a lightweight, open-source Android TTS engine that exposes Google's ML Kit
GenAI speech models through the standard Android `TextToSpeech` API. Target EPUB
and document narration, @Voice Aloud Reader, system-wide expressive voices,
standalone auditioning/model management, and offline synthesis after installation.

## Starting point and identity

Extract `android/speech` from `googlesamples/mlkit`, preserving Apache 2.0 licensing
and attribution. Retain the existing Groovy Gradle build rather than migrating it.

| Property | Value |
| --- | --- |
| Name | `genai-tts-bridge` |
| Application ID / namespace | `org.genaitts.bridge` |
| Language | Kotlin |
| Build | Gradle, Groovy |
| Minimum SDK | 26 |
| Compile / target SDK | 35 |
| JVM target | 17 |
| License | Apache 2.0 |
| Initial device | Galaxy S25 Ultra |
| ML Kit dependency | `com.google.mlkit:genai-text-to-speech:1.0.0-alpha1` |

Upstream extraction commit: `8cb8b8792b28568c59a8bf70cb7af94522ffa1f6`.
Upstream uses AGP 8.7.3 and Kotlin 2.3.0; the standalone wrapper uses Gradle 8.9.

## Milestone 0: synthesis feasibility — mandatory gate

Build the unmodified sample, audition the eight documented voices (discover them
dynamically), and modify `performSynthesis()` to capture every `AudioAvailable`
payload in an app-private file. Record statuses and propagate SDK errors.

Determine on supported hardware:

- Whether chunks contain a complete generated utterance.
- PCM encoding, sample rate, channel count, and any container framing.
- Whether generation is playback-paced or faster than real time.
- Whether internal playback can be disabled through a supported API.
- Whether generation works with the screen off.
- Whether generation works in airplane mode after models are installed.

| Verified SDK behavior | Implementation strategy |
| --- | --- |
| Audio returned without playback | Normal Android TTS bridge |
| Playback optional | Disable internal playback, then implement bridge |
| Playback mandatory | Investigate supported alternatives before proceeding |
| Only direct playback is usable | Consider standalone reader integration |

Never supply a silent dummy stream to disguise direct playback: this would break
file synthesis and Android queue, focus, and progress contracts. Avoid substantial
backend refactoring until this gate is complete. See `../feasibility.md` for the
test protocol and current evidence.

**Milestone 0 outcome: passed on the tested S25 Ultra.** Public Google Android
`synthesizeToFile()` supplies complete PCM without audible playback; its audio
matches the intended SDK preview. All eight voices rendered correctly according
to the owner. Detailed star02 evidence includes format, faster-than-playback
completion, offline synthesis, promptly-screen-locked completion, cancellation,
and recovery. See the [recorded decision](../feasibility.md#exit-decision).

## Prototype architecture after feasibility — 0.2.0

```text
External readers -> GenAITtsService -> ReaderSynthesis -> GenAIBackend
                                                            |
TextToSpeechActivity file captures -> shared exact-voice/rate preparation
                                                            |
                                    guarded Google Android TTS connection
                                      synthesizeToFile / format / PCM

TextToSpeechActivity model tools -> ML Kit discovery/status/downloads
```

The feasibility result selects ML Kit for voice/model management as needed and
an explicitly Google-bound public Android `synthesizeToFile()` connection for
silent synthesis and actual format/PCM callbacks. Do not use the SDK's `speak()`
preview path for service synthesis or bind to the bridge's own system-default
engine. The 0.2.0 prototype implements the native provider layer with a reusable
backend and per-operation connections. Broader model-management extraction remains
future work; the activity retains its separately owned SDK client.

Retain and simplify `TextToSpeechActivity.kt` and its layout. Remove recognition,
translation, and earcons. `GenAIBackend.kt`, `GenAITtsService.kt`,
`VoicePreferences.kt`, and `res/xml/tts_engine.xml` are now present.

### Shared provider layer (prototype)

Current reader boundary; activity capture shares exact voice/rate preparation:

```kotlin
interface ReaderBackend {
    suspend fun voices(): List<BridgeVoice>
    fun synthesize(text: String, voice: String, rate: Float): Flow<FileSynthesisEvent>
}
```

- Reuse the backend per owner and discover voices dynamically. The first prototype
  opens/closes a Google connection per operation for simple isolated ownership;
  long-lived provider connection reuse is a future latency improvement.
- Disable automatic fallback; never silently substitute voices.
- `ReaderSynthesis` serializes active work and supports Stop/close from another thread.
- Map provider, storage, request, output, timeout, and cancellation errors to Android TTS errors.
- Never log user-provided text in release builds.
- Separate activity/service ownership so closing settings cannot interrupt service speech.

### Android TTS service (prototype)

Export `.GenAITtsService` with `android.intent.action.TTS_SERVICE`, the default
category, and `android.speech.tts` metadata pointing to `@xml/tts_engine`.
The XML declares `org.genaitts.bridge.TextToSpeechActivity` as settingsActivity.
Standard check-data/sample-text activities respond to Android setup requests;
install-data opens settings. The prototype exposes only dynamically discovered
offline US star voices. The owned client pins its fallback default to Google;
`GoogleTtsContext` additionally refuses non-Google direct bindings. This prevents
recursive routing into this bridge, including newer Android's manager-mediated
connections which bypass Context.bindService. No actual-bound-engine identity
query exists in the public API; exact voice checks remain required.

| Method | Responsibility |
| --- | --- |
| `onSynthesizeText` | Resolve voice/model; synchronously stream verified PCM |
| `onStop` | Cancel active coroutine and call backend stop |
| `onGetLanguage` | Return configured language |
| `onIsLanguageAvailable` | Check availability |
| `onLoadLanguage` | Resolve a voice for a language |
| `onGetVoices` | Enumerate discovered voices with installation information |
| `onLoadVoice` | Validate selected voice |
| `onIsValidVoiceName` | Validate stable voice identifier |
| `onGetDefaultVoiceNameFor` | Return configured default |

Resolve the exact requested voice, verify model availability, call callback start
with the verified PCM format, collect via `runBlocking`, forward frame-aligned
chunks no larger than `callback.maxBufferSize`, then complete or fail.
All callback calls must remain on the original synthesis thread. Do not return
before synthesis terminates. Track an active cancellation job, handle callback
rejections, stop/error/completion correctly, and support `synthesizeToFile()`.

Version 0.2.1 separates bounded IO provider production from the synchronous output
consumer. Its timeout budgets cumulative catalog/provider wait, excluding Android
output callbacks that can legitimately block at playback pace. It also adds a
bounded process-memory, explicitly copied reader trace with no text/audio/IDs or
free-form errors, distinguishing provider errors, catalog failure, timeouts and
output rejection. A reported equation omission is already present in direct
provider output; no content rewrite/chunking workaround is implemented yet.

Version 0.2.2 drains generation to an exact private PCM spool (64 MiB cap), waits
for DONE and normal provider cleanup, then starts and replays Android output on
the original synthesis thread. This decouples generation from playback backpressure
at the cost of first-sound latency and transient storage. Failures cannot play a
partial generation prefix; WAV/PCM cleanup is scoped and checked before successful
completion. Pre-start errors use Android error/done finalization without dummy
audio. This is a controlled reader-stall experiment, not a verified device fix or
solution for semantic provider omissions.

Version 0.2.3 adds independently produced growing-file streaming with a selected
startup audio duration (Immediate / 250 ms default / 1 s / 3 s) and retains Full
generation mode. Only short spool I/O is synchronized; no Android output call holds
the spool lock or stalls provider draining. Conflated metadata signals do not carry
PCM, so producer memory does not grow with playback lag. DONE, normal provider
cleanup, exact replay and spool cleanup remain required before successful done.
Streaming can play a prefix before a later error; full mode retains prevalidation.
The provider's independent deadline covers catalog plus generation time, excluding
playback; consumer wait is also bounded. No text rewriting/splitting is introduced.

### Settings and auditioning

Retain locale selection, voice discovery, downloads, and preview. Add model status,
Stop, and a shortcut to Android TTS settings. Preserve preview text after synthesis
for voice comparisons. After feasibility, persist default voice and locale using
`SharedPreferences` and allow explicitly setting a selected voice as default.
The 0.2.0 settings action implements this for US English only; other audition
locales remain available for experiments but cannot become service defaults.
Show dynamically discovered voices rather than hard-coding names or gender/pitch.
Version 0.2.2 adds a separate About activity for installed version/build metadata
and a separate Reader Log activity for selectable bounded process-memory entries,
with explicit Refresh/Copy and no provider query or persisted snapshot. Trusted
main-branch APKs use a persistent private test signer for update continuity;
see [test signing](../test-signing.md).
Version 0.2.3 adds Engine controls for private persistent suspension and startup
buffering. Suspension cancels active owned work, prevents new catalog/synthesis
connections, and leaves models installed. Settings creates its SDK client lazily
and closes it after each explicit operation. Neither SDK close nor Android shutdown
is a documented GPU-unload guarantee; battery/GPU effects need hardware measurement.

## Implementation checklist

### Sprint 0 — feasibility

- [x] Build Google's unmodified sample.
- [x] Audition all eight documented voices (owner reported correct rendering).
- [x] Capture and characterize audio chunks (verified star02 PCM and complete passage).
- [x] Resolve internal playback behavior (public Android file synthesis yields the same PCM silently; SDK preview uses speak).

### Sprint 1 — standalone application

- [x] Extract and rename the sample project.
- [x] Remove recognition, translation, and earcons.
- [x] Extract shared synthesis provider layer after the feasibility gate (native reader backend and shared exact selection/rate preparation).
- [x] Persist default voice and locale (explicit US-English prototype settings action).

### Sprint 2 — TTS integration

- [x] Register Android TTS service (0.2.0; owner confirmed basic rendering through @Voice).
- [x] Implement synchronous synthesis adapter (thread/frame/buffer/terminal contracts unit-tested).
- [x] Implement service cancellation and error handling (concurrent Stop/recovery unit-tested).
- [x] Expose discovered offline US voices through Android with provider installation flags (device test pending).

### Sprint 3 — reader integration

- [ ] Test Android TTS preview.
- [x] Test @Voice Aloud Reader (owner-confirmed basic text rendering in 0.2.0; extended use/edge cases pending).
- [ ] Test `synthesizeToFile()`.
- [ ] Test screen-off and offline reading.
- [ ] Test 30 minutes of continuous narration.

### Sprint 4 — release

- [ ] Document verified device requirements and limitations.
- [x] Add build and installation instructions.
- [ ] Publish source and release APK (initial source publication is separate).

The owner requested a modest native speech-rate experiment after feasibility.
Version 0.1.7 tests public Android `setSpeechRate()` with 0.9×/1.0×/1.2× file
requests; owner listening and verified captures demonstrate a duration/pace effect
for star02 on the tested phone. Other voices, rates above 2.0×, exact scaling, and
the provider maximum remain unverified. Version 0.2.0 forwards Android reader rate
50..200% without clamping; no persistent rate preference or pitch adjustment is
implemented. Reader-rate behavior still requires integration testing. Version 0.1.8 adds requested 1.4×,
1.6×, and 2.0× for a wider comparison; owner listening and verified captures show
continued duration/pace changes through 2.0× using the earlier 1.0× baseline.
2.0× remains an application test bound, not a documented provider maximum.
Defer pitch adjustment, word highlighting, text normalization, and custom audio
processing until basic narration works. The initial 320–580 LOC
estimate for a post-feasibility bridge excludes tests/documentation and is not a
scope or correctness limit.

## References

- [ML Kit sample](https://github.com/googlesamples/mlkit/tree/master/android/speech)
- [Original TTS activity](https://github.com/googlesamples/mlkit/blob/master/android/speech/app/src/main/java/com/google/mlkit/genai/speech/demo/TextToSpeechActivity.kt)
- [ML Kit TTS guide](https://developers.google.com/ml-kit/genai/text-to-speech/android)
- [SpeechSynthesizer](https://developers.google.com/android/reference/com/google/mlkit/genai/texttospeech/SpeechSynthesizer)
- [TextToSpeechService](https://developer.android.com/reference/android/speech/tts/TextToSpeechService)
- [SynthesisCallback](https://developer.android.com/reference/android/speech/tts/SynthesisCallback)
