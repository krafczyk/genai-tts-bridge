# Android / @Voice prototype — 0.2.x

Version 0.2.0 (code 10) registers **GenAI TTS Bridge** as a standard Android TTS
engine. After installing it, the owner confirmed successful basic text rendering
through @Voice. This is the first reader integration pass, distinct from the
earlier activity-only feasibility results. Android's own preview, detailed
Stop/rate/queue behavior, and long-running service narration remain to be reported.
Version 0.2.1 (code 11) adds playback-safe provider-wait budgeting and a bounded
text-free reader trace for an observed `ERROR_SERVICE` failure. This addresses a
separately identified timeout defect; the cause of the reported error still needs
its own trace, and the equation model/provider omission is not fixed.
Version 0.2.2 (code 12) spools complete provider PCM before playback as a controlled
stall experiment, finalizes pre-start errors, and adds separate About/Reader Log
activities. The 0.2.1 trace showed successful completion and explicitly stopped
incomplete requests; the owner reported eventual retry/advancement without a popup.
That trace did not reproduce the earlier -4 or establish the initiator of Stop.
The owner subsequently reported 0.2.2 no longer fails as before, with the same
speech-content errors and a long startup wait. Version 0.2.3 (code 13) adds
independent growing-file streaming with selectable startup buffering, plus explicit
engine suspension/disconnection. These changes require a fresh phone comparison.

## Scope

- US English (`en-US`, Android `eng-USA`) only. Voices are dynamically discovered
  from Google's offline US star catalog; the eight previously auditioned voices
  should appear when the provider exposes them. Ordinary Google voices are not used.
- Exact voice selection and explicit default voice/locale in app settings. An
  explicit reader voice wins over the app default. If a saved/requested voice is
  removed, synthesis fails rather than choosing a replacement. With no saved or
  explicit voice, the first sorted discovered US GenAI voice is the initial default.
- Reader-requested rate 50–200% is forwarded as 0.5–2.0 via public `setSpeechRate`.
  Hardware evidence currently covers the offered 0.9×/1.0×/1.2×/1.4×/1.6×/2.0×
  settings for star02. Rate scaling is approximate and is not verified for every voice.
  Out-of-range requests fail; they are not silently clamped.
- **Normal pitch only** (100%, usually 1.0× in readers). Non-normal pitch requests
  fail explicitly. No word-level range/highlight callbacks or SSML support is added.
- Android handles audio playback, queueing, focus, and the reader's file destination.
  The engine synthesizes to a private transient provider WAV while spooling real
  callback PCM into a second private file capped at 64 MiB. DONE and normal provider
  cleanup must finish before successful Android done. Full generation mode requires
  cleanup before start/audio and plays no failed prefix. Early streaming can start
  sooner, but a late failure may follow a spoken prefix. Exact PCM is forwarded
  synchronously in bounded frame-aligned pieces; cap/storage failures are errors,
  never truncated successful audio.
- Each provider operation owns an independent Google-targeted connection, with
  its client default pinned to Google and non-Google direct binds refused. Connection
  setup per request adds some overhead; no persistent service model client is kept
  in this prototype. Closing settings cannot close the reader's connection.
- An independent IO producer drains provider callbacks to the capped spool. Only
  conflated format/count/terminal metadata signals reach the original synthesis thread;
  no playback callback holds the spool lock or backpressures generation. The two-minute
  catalog/generation deadline is independent of playback, with a bounded cumulative
  consumer-wait budget as well. Android callbacks stay on the original thread;
  audioAvailable can legitimately wait for playback buffers to drain.
  Provider cleanup and blocking platform calls remain cooperative; this is not a
  hard overall playback deadline or a guarantee that every binder call is interruptible.
- Full generation before playback adds first-sound latency and temporary disk
  usage. It removes playback backpressure from generation, but whether that improves
  the observed intermittent completion stall remains unverified on the phone.

Models must already be installed using the app's existing voice/model tools.
The service never invokes ML Kit downloads automatically. Google's public
`setVoice()` may initiate its documented additional-data loading; provider failures
remain errors. Missing-data flags can be stale, as recorded in the feasibility guide.

## Setup and short-reader test

1. Install the 0.2.3 main-branch debug APK over 0.2.2; the persistent signer is unchanged.
   Old 0.2.0/0.2.1 builds used different
   signing keys and require a one-time uninstall; export needed captures first.
   See [signing and updates](test-signing.md). Open **About** to confirm 0.2.3 / code 13.
2. Open the app, query **en-US**, select the installed **star02** voice, then tap
   **Use selected voice as engine default**. This saves only the default voice/locale;
   the file-test rate selector does not control reader speed.
3. Open **Android TTS settings**. Select **GenAI TTS Bridge**, US English, normal
   speed, and normal pitch. Try Android's sample/preview. Setup data checks and
   sample-text requests have standard Android responders; install-data opens app settings.
4. In **@Voice Aloud Reader**, open its voice/TTS settings and select **GenAI TTS
   Bridge** and the US star02 voice (wording varies by reader version). If it uses
   Android's preferred engine, the choice from step 3 should apply. Reselect the
   engine or restart the reader if it cached its voice list before installation.
5. Read a short, non-sensitive paragraph. Confirm correct speech with a single
   playback stream. Then test roughly **1.2×** and **1.6×** using the reader's speed
   control, keeping pitch normal. Report reader settings as displayed; reader
   percent/slider labels may differ from the multiplier sent to Android.
6. Tap the reader's **Stop**, then resume/restart reading. Try a second exposed
   voice. Return to the bridge's settings and close them during reading to check
   that activity ownership does not interrupt the service.

First report whether **Android preview** and **@Voice** both work, which voice and
rate were used, any duplicated/missing speech, and whether Stop/recovery works.
If either fails, report the exact reader-visible error and use the bridge's
**About → View reader log → Copy log** action immediately,
before retries/restarting. The separate **Provider / version / voice report** option
performs the older provider/catalog checks. **Copy diagnostics** also retains direct
reader-trace copying and a **View reader log** shortcut. About and Reader Log are
separate activities; the log has selectable entries and manual Refresh/Copy, and
refreshes on return. Viewing/copying it does not contact Google. Both reports omit book text/audio.
**Export capture does not capture reader requests**: its latest
file remains a separate explicit preview/file experiment and is not reader evidence.

## Reported equation-narration issue

The owner reported a repeatable mathematical-narration passage with omitted or
repeated clauses and apparent failure to advance in @Voice, across the voices and
speeds tried. The owner then reproduced the same missing speech in a directly
saved provider WAV at star02/1.0×. Its verified capture has complete, matching
WAV/callback PCM and a normal DONE event, so the omission already exists in the
Google provider/model output, independently of @Voice playback. Provider text
normalization versus model generation is not yet distinguished; no workaround is
verified. The owner confirmed ordinary three-sentence text advances normally with
the bridge, but the equation run later raises `ERROR_SERVICE` (`-4`) after a delay.
This is an engine-error investigation, not evidence of a global one-at-a-time reader
mode. The current popup does not identify which internal failure produced `-4`.
See the [investigation record](feasibility.md#reported-equation-narration-omission-and-reader-stall--investigating).

## Engine controls and startup buffering — 0.2.3

Open **Engine controls** from the main screen. The startup selector is measured in
**generated audio duration**, not a sleep timer, provider chunk count, or input length:

| Setting | Playback starts |
| --- | --- |
| Immediate | As soon as valid nonempty PCM is available; no deliberate startup accumulation |
| 250 ms (default) | After at least 250 ms of generated PCM |
| 1 second / 3 seconds | After the selected duration of generated PCM |
| Full generation | Only after successful generation and provider cleanup, as in 0.2.2 |

A shorter utterance starts on successful completion even if below the selected
threshold. Changes affect subsequent requests, including queued requests when the
service begins them. All modes keep a capped 64 MiB private spool to separate fast
production from slow playback; Immediate is not a claim of zero internal buffering.
Lower startup amounts can reduce latency but may underrun if generation falls behind,
and may play a prefix before a later provider/storage failure. No automatic mode
fallback or speech rewriting is applied. Google can still take time to produce the
first chunk; the selector cannot remove that latency.

When done, **stop reading in @Voice first**, then tap **Suspend engine and disconnect**.
This persists suspension, cancels active bridge work, closes owned clients during
cleanup and blocks new catalog/synthesis work until **Enable engine** is tapped.
Already queued Android playback is controlled by the reader/framework; the settings
button is not a replacement for its Stop button. Restarting the bridge does not
enable a suspended engine. Enabling alone opens no model/speech client; the next
explicit provider action or reader request does. About, Reader Log and capture
export remain usable while suspended; provider diagnostics need enablement.

The settings SDK client is now lazy and closes after every owned operation. Reader
Google connections already close after each generation, including while playback
continues. Public SDK `stop()`/`close()` and Android `stop()`/`shutdown()` release
our work/connections; **no supported GPU-unload or CPU/GPU choice exists in the
pinned public API**. Google owns model residency, and resident GPU memory does not
by itself establish active GPU compute or idle battery drain. Battery savings and
actual provider unload have not been measured. Do not force-stop/delete Google's
shared speech service or models as part of this control.

Phone comparison:

1. Confirm 0.2.3 in About and normal pitch; keep the same voice/rate/text throughout.
2. Compare Full, 250 ms and Immediate on ordinary paragraphs, then the equation.
   Note the initial wait, mid-speech gaps, sentence advancement, errors and Stop/recovery.
3. Copy Reader Log after each run. `startup_buffer_ms` is `full` or the chosen number;
   early streaming may show output start before provider DONE/closure. Successful
   requests still require equal provider/buffered/forwarded bytes and accepted done.
4. Stop @Voice, suspend the engine, leave it idle, and observe heat/battery over a
   comparable interval. If the reader requests speech while suspended it should get
   an error with ENGINE_SUSPENDED, without a provider connection. Restart the bridge
   to check persistence, then enable and retry. A battery observation is not direct
   proof of GPU unload; report conditions rather than attributing it automatically.

## Compare reader completion in Full generation mode

1. Select Full generation in 0.2.3 and use the bridge in @Voice with star02, normal pitch,
   and a known rate. The supplied 0.2.1 trace recorded 126%; use the same displayed
   reader setting for the first comparison and record it.
2. Read ordinary sentences first, then retry the previously supplied equation in
   the same reader context. Do not change the words or split clauses for this test.
3. If reading stalls, note whether any sound began, any error/approximate delay,
   and any manual Stop/navigation. Open **About → View reader log**, Refresh and Copy.
   An active snapshot is useful; take another after a popup or recovery if one occurs.
   Paste it into the conversation or save a plain `.txt` and transfer it to Downloads.
4. If it now completes, copy the trace after completion too; a success report helps
   compare provider DONE/cleanup with accepted Android callback.done. Skipped words
    can still persist independently because the native provider generated them that way.
5. For successful requests, `provider_done_ms` and `provider_closed_ms` should precede
   `output_start_ms`, with `provider_flow_failed=false`, equal provider/buffered/
   forwarded bytes and `callback_done_accepted=true`. Output start records the
   attempted callback, not its acceptance. Stopped/failed generation should have
   no output start and zero forwarded bytes. Test Stop during generation and playback,
   then retry ordinary text to check recovery.

The `GENAI_TTS_READER_TRACE_V1` report retains the latest eight requests in the
shared app process only. It records fixed phase/result labels, counts, lengths,
voice/rate/pitch metadata, reported PCM format, provider-DONE/flow-end times,
startup buffer choice, buffered/forwarded byte totals, attempted output-start time, output-callback time,
provider-wait time and final callback
acceptance. Unknown means an event/value was not observed or is inapplicable.
Provider bytes can exceed forwarded bytes during prefetch, cancellation or failure.
No book text, audio, text hashes, reader utterance IDs, arbitrary status strings,
or exception messages are retained; nothing is auto-uploaded or written to a log.

## Follow-up integration checks

After the short test passes, test reader file output if available, offline reading
(airplane mode on with Wi-Fi off), screen-off reading, interruption by another
audio source, sentence/paragraph queue transitions, and 30 minutes of narration.
Activity file synthesis under a briefly locked screen does not establish a
background reader's long-run/deep-sleep behavior. No extra wake lock or foreground
service is introduced just to force a pass.

Reader requests are not saved as diagnostic captures or logged. The provider's
temporary `no_backup/reader-audio/reader-*.wav` and `reader-buffer-*.pcm` are deleted
on normal/error/cancelled completion; process death may leave partial files, removed
by scoped cleanup on next service startup. The log view does not save a diagnostic
snapshot in Android view state. Backups are disabled. Explicit activity-generated captures remain separate
and follow the existing export/removal instructions.
