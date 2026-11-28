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

## Intended architecture after feasibility

```text
External readers -> GenAITtsService ----+
                                      +-> GenAIBackend -> ML Kit / Android TTS
TextToSpeechActivity ------------------+                     |
                                                Google Speech Recognition
                                                & Synthesis / device models
```

The feasibility result selects ML Kit for voice/model management as needed and
an explicitly Google-bound public Android `synthesizeToFile()` connection for
silent synthesis and actual format/PCM callbacks. Do not use the SDK's `speak()`
preview path for service synthesis or bind to the bridge's own system-default
engine. This is the intended post-gate implementation, not an existing backend.

Retain and simplify `TextToSpeechActivity.kt` and its layout. Remove recognition,
translation, and earcons. Eventually add `GenAIBackend.kt`, `GenAITtsService.kt`,
`VoicePreferences.kt`, and `res/xml/tts_engine.xml`.

### Shared backend (future)

Proposed internal surface, adapted to actual SDK signatures:

```kotlin
class GenAIBackend : AutoCloseable {
    fun getVoices(locale: Locale): List<VoiceInfo>
    fun checkStatus(voice: VoiceInfo): Int
    fun download(voice: VoiceInfo): Flow<DownloadStatus>
    fun synthesize(text: String, voice: VoiceInfo): Flow<ByteArray>
    fun stop()
    override fun close()
}
```

- Reuse a long-lived synthesizer per owner and discover voices dynamically.
- Disable automatic fallback; never silently substitute voices.
- Serialize synthesis and support cancellation from another thread.
- Map SDK errors to Android TTS errors.
- Never log user-provided text in release builds.
- Separate activity/service ownership so closing settings cannot interrupt service speech.

### Android TTS service (future)

Export `.GenAITtsService` with `android.intent.action.TTS_SERVICE`, the default
category, and `android.speech.tts` metadata pointing to `@xml/tts_engine`.
The XML must declare `org.genaitts.bridge.TextToSpeechActivity` as settingsActivity.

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

### Settings and auditioning

Retain locale selection, voice discovery, downloads, and preview. Add model status,
Stop, and a shortcut to Android TTS settings. Preserve preview text after synthesis
for voice comparisons. After feasibility, persist default voice and locale using
`SharedPreferences` and allow explicitly setting a selected voice as default.
Show dynamically discovered voices rather than hard-coding names or gender/pitch.

## Implementation checklist

### Sprint 0 — feasibility

- [x] Build Google's unmodified sample.
- [x] Audition all eight documented voices (owner reported correct rendering).
- [x] Capture and characterize audio chunks (verified star02 PCM and complete passage).
- [x] Resolve internal playback behavior (public Android file synthesis yields the same PCM silently; SDK preview uses speak).

### Sprint 1 — standalone application

- [x] Extract and rename the sample project.
- [x] Remove recognition, translation, and earcons.
- [ ] Extract shared synthesis backend after the feasibility gate.
- [ ] Persist default voice and locale.

### Sprint 2 — TTS integration

- [ ] Register Android TTS service.
- [ ] Implement synchronous synthesis adapter.
- [ ] Implement service cancellation and error handling.
- [ ] Expose installed voices through Android.

### Sprint 3 — reader integration

- [ ] Test Android TTS preview.
- [ ] Test @Voice Aloud Reader.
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
for star02 on the tested phone. Other voices, broader rates, exact scaling, and
the provider maximum remain unverified. This is not implemented reader-rate
forwarding or a persistent speed preference. Version 0.1.8 adds requested 1.4×,
1.6×, and 2.0× for a wider controlled comparison; their device effects remain
unverified and 2.0× is an application test bound, not a documented provider maximum.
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
