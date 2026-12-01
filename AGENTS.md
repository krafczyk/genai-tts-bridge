# GenAI TTS Bridge engineering guidance

## Environment

- This standalone Android development environment has short name `genai-tts-bridge`.
- Work only in this repository. Preserve unrelated work in the enclosing directory.
- Use `/tmp/opencode/genai-tts-bridge` for downloaded tools, Gradle caches,
  build outputs, and test artifacts. `GENAI_TTS_BUILD_ROOT` overrides build outputs.
- Retain the upstream Groovy Gradle build, AGP 8.7.3, Kotlin 2.3.0, API 26/35,
  JVM target 17, and ML Kit TTS `1.0.0-alpha1` unless explicitly requested otherwise.
- Run Gradle on JDK 17 or 21. The source/bytecode target remains 17.
- Run one Gradle build/test suite at a time with at most two workers.

## Milestone gate

Read `docs/plans/implementation-spec.md` and `docs/feasibility.md` before changing
synthesis behavior. Complete the device feasibility gate before adding a TTS
service or extracting a shared backend. Never simulate synthesis with silent audio.
Keep original attribution and mark modified upstream files.

## Threat model and audit policy

Protected state is preview text, captured audio, model selections, signing keys,
and unrelated shared-worktree changes. The device owner and installed Google
Speech Recognition & Synthesis service are trusted; preview input, SDK responses,
network failures, and external callers must be handled as fallible inputs.
Google Maven/Play deliver external dependencies and models. Runtime SDK behavior
requires supported real hardware; emulator/build success is not device evidence.
Do not record preview text in logs or diagnostics. Keep captures app-private and
exclude captures and credentials from Git. No credentials are needed for tests.
Only an activity owns the current SDK client; concurrent synthesis must be
prevented and stop/destroy must cancel it. The read-only diagnostic probe owns a
separate Android TTS connection, must always close it, and exports only text-free
version/voice metadata after an explicit clipboard action. Shared worktrees
require scoped staging.
The explicit voice-data preparation action may select the unique exact offline
platform voice to trigger its documented additional-data download. It must never
speak or substitute another voice, must retain the connection while polling, and
must close it on success, failure, cancellation, or timeout. Readiness flags alone
are not proof of synthesis success.
Capture sharing must require an explicit user action, include only the fixed
capture files, and use an app-private cache archive with a read-only FileProvider
grant. Keep original captures and outcome metadata intact; never auto-upload them.
Text-only attachment export must losslessly encode that ZIP with length/checksum
metadata and save only to an explicit Android document-picker destination. Restore
only a scoped pending cache filename across recreation. Destination writes can
fail or be interrupted; never report a partial document as successfully saved.
The explicit file-synthesis experiment must use public Android synthesizeToFile
with the unique exact offline voice, never speak or auto-play its output. Capture
onBeginSynthesis format and raw callbacks; do not guess a format when it is absent.
Serialize it with all other UI work, stop/close its independent connection on all
outcomes, and retain errors/partial files. Bundles may include only the fixed
additional synthesis.wav for declared file experiments with consistent size
metadata. Direct audio saves require a completed latest file experiment and a
user-selected document destination. A completed request is not proof of inaudible
generation or complete/correct GenAI speech; those require device comparison.
The requested file-rate experiment must call public setSpeechRate before synthesis,
record the requested multiplier and acceptance/rejection, and never claim acceptance
proves a speed change. Keep the selector separate from SDK preview, reset the rate
explicitly for each owned connection, and preserve unmodified provider PCM/WAV.
The prototype service supports discovered offline en-US star voices only. Keep its
backend independent of settings. Pin the owned TextToSpeech client's default to
Google and use GoogleTtsContext to refuse non-Google direct bindings. Modern
manager-mediated binds bypass Context.bindService; never rely on that guard alone
to prevent recursive binding to this bridge. Report the real system preference
separately, without changing it. The public API cannot query actual engine identity.
All Android SynthesisCallback calls must stay on the original synthesis thread; bound each
buffer by callback.maxBufferSize and actual PCM frame size. Propagate reader rate
50..200% without clamping, require normal pitch, and report unsupported requests.
Reader text/audio must never enter feasibility captures, preferences, or logs.
Reader request diagnostics may retain only bounded process-memory metadata:
lengths, canonical voice/settings, fixed phase/result enums, sanitized format,
counts/timing and numeric error codes. Never retain text/audio, text hashes,
caller utterance IDs, arbitrary status/voice strings or exception messages. Copy
the reader trace only on explicit user action; it must not query the provider.
The reader timeout budgets provider/catalog wait, not wall-clock playback: Android
audioAvailable may legitimately block at playback pace. Keep provider production
bounded/off-thread and all Android output callbacks on the original synthesis
thread. DONE plus normal producer cleanup must precede accepted callback.done.
Version 0.2.3 adds explicitly selected early streaming/startup buffers alongside
0.2.2 full-generation mode. Drain provider PCM independently to a private capped
64 MiB spool; Android playback must never hold the spool lock or block its producer.
Full mode requires provider cleanup before playback and never plays an incomplete
prefix; streaming may play a prefix before a later error, never report it successful.
Replay exact PCM without resampling and keep bounded frame-aligned buffers.
Finalize pre-start failures with error then done
as required by Android; explicit caller Stop is already framework-owned. A provider
STOP without a caller Stop is an error, not a silently abandoned reader request.
Delete transient reader WAVs/PCM after every result/cancellation and clean only scoped
reader-*.wav and reader-buffer-*.pcm orphans at service startup. The separate About
and Reader Log activities must not query synthesis or persist diagnostic view state.
Persist only an explicitly selected US
default voice/locale. A service build is not proof of Android/@Voice compatibility;
follow docs/reader-prototype.md and record device results in docs/feasibility.md.
Persist explicit engine suspension and startup-buffer settings only. Suspension
cancels owned work and prevents new provider connections until explicitly enabled.
Create the settings SDK client lazily and close it after owned operations. Public
stop/close/shutdown releases our clients, not a guaranteed GPU-model eviction;
never claim GPU idleness, battery savings or provider unload without evidence.
In scope: SDK/download errors, cancellation, partial captures, storage failure,
device incompatibility, and accidental disclosure through logs or backups.
Out of scope: rooted devices, malicious OS/Google service, model-provider
compromise, and an attacker controlling the developer's GitHub credentials.
Audit findings must separate impact, likelihood, confidence, priority, evidence,
and disposition. P0/P1 block completion; P2/P3 are non-blocking unless promoted.

## Verification and shipping

Use focused JVM tests for capture correctness and diagnostic failure/cancellation
cleanup, then `:app:assembleDebug`,
`:app:testDebugUnitTest`, and `:app:lintDebug` for closeout. Record unavailable
hardware checks honestly in `docs/feasibility.md`. Do not claim offline or
screen-off support before device verification. Remote shipping needs an explicit
user request; this project's initial repository publication is requested.
Main-branch Actions APKs use the private persistent test key described in
docs/test-signing.md. Keep .signing/ ignored; never expose key bytes in Git, logs,
test output or artifacts. Only trusted push-to-main signing may receive the
repository secret, after Gradle verification; PR/other-branch artifacts are explicitly
ephemeral. Check the expected public certificate fingerprint before publishing.
