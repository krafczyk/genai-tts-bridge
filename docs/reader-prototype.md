# Android / @Voice prototype — 0.2.0

Version 0.2.0 (code 10) registers **GenAI TTS Bridge** as a standard Android TTS
engine. It is ready for its first device/reader compatibility test; no successful
Android TTS preview, @Voice session, or long-running service narration is claimed
from the earlier activity-only feasibility results.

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
  The engine itself only synthesizes to a private transient file and streams its
  real PCM callbacks, synchronously and in bounded frame-aligned pieces.
- Each provider operation owns an independent Google-targeted connection, with
  its client default pinned to Google and non-Google direct binds refused. Connection
  setup per request adds some overhead; no persistent service model client is kept
  in this prototype. Closing settings cannot close the reader's connection.

Models must already be installed using the app's existing voice/model tools.
The service never invokes ML Kit downloads automatically. Google's public
`setVoice()` may initiate its documented additional-data loading; provider failures
remain errors. Missing-data flags can be stale, as recorded in the feasibility guide.

## First phone test

1. Install the 0.2.0 debug APK over the current application.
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
**Copy diagnostics** action. That action contains provider/catalog/version data,
not book text. **Export capture does not capture reader requests**: its latest
file remains a separate explicit preview/file experiment and is not reader evidence.

## Follow-up integration checks

After the short test passes, test reader file output if available, offline reading
(airplane mode on with Wi-Fi off), screen-off reading, interruption by another
audio source, sentence/paragraph queue transitions, and 30 minutes of narration.
Activity file synthesis under a briefly locked screen does not establish a
background reader's long-run/deep-sleep behavior. No extra wake lock or foreground
service is introduced just to force a pass.

Reader requests are not saved as diagnostic captures or logged. The provider's
temporary `no_backup/reader-audio/reader-*.wav` is deleted on normal/error/cancelled
completion; process death may leave a partial file, removed on next service
startup. Backups are disabled. Explicit activity-generated captures remain separate
and follow the existing export/removal instructions.
