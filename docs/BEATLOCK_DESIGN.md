# BEATLOCK engine design

## Product contract

BEATLOCK is a two-deck, button-driven beat synchronization system.

- Pressing **SYNC on Deck A** makes A the follower and Deck B the leader.
- Pressing **SYNC on Deck B** makes B the follower and Deck A the leader.
- The follower's effective tempo is matched to the leader's effective tempo.
- A full Beat Lock also aligns beat phase and bar position using analyzed beat grids.
- The leader is not altered by a follower's SYNC action.
- If the reference deck is not loaded or BPM is not trustworthy, the engine refuses to guess.
- If beat-grid confidence is low or missing, the engine can report tempo-only matching, but must not claim Beat Lock.

This follows established DJ behavior: Serato documents tempo matching plus beat-grid/bar alignment for Beat Sync, and separately distinguishes Tempo Sync where phase is not locked. Mixxx's published EngineSync design uses a central coordinator with explicit leader/follower decks. MixMaster's Kotlin coordinator is independently written and does not copy source code from these products.

## Control flow

1. User presses one deck's SYNC button.
2. That deck becomes the follower; the opposite deck is the reference leader.
3. Read the source BPM and current playback-rate multiplier of both tracks.
4. Compute the leader's effective BPM and the follower playback-rate ratio.
5. Reject the request when the required ratio is outside the configured pitch/time-stretch range.
6. If both decks have reliable grids, calculate a follower seek point that matches the leader's fractional beat phase and beat-in-bar.
7. Apply the returned speed/time-stretch and optional seek through the audio backend.
8. Keep monitoring phase drift; apply small corrections without repeatedly jumping the playhead.

## Reference audio architecture

The Android production target is a **single shared PCM output clock**, not two independent high-level media players.

- **Oboe/AAudio** is the planned low-latency output layer. The output callback should do bounded DSP only; no file I/O, blocking locks, allocation or heavy analysis.
- **SoundTouch** is the first time-stretch candidate because it separates tempo from pitch. Its LGPL licensing obligations must be reviewed before shipping; the project must include the required notices and source availability.
- A central mixer will combine two decoded deck streams with gain, EQ/filter and equal-power crossfade before sending one output stream.

The current Media3 implementation is a useful playback/UI prototype but changing Media3 playback speed also affects pitch. It is not yet the final professional DJ sound engine.

## Beat analysis and calibration

The current analyzer decodes up to the first 45 seconds to mono PCM and creates a 10 ms energy-onset envelope. It then estimates periodicity with normalized autocorrelation and estimates a provisional downbeat lane.

The candidate selector was hardened for half/double-time ambiguity: it now considers credible local periodic peaks and can prefer a supported faster pulse when a strong half-time accent was masking every second beat. The reported confidence is the selected candidate's score, rather than the strongest score from a possibly incorrect half-time hypothesis. Therefore a BPM may be displayed while the grid is still rejected for full Beat Lock.

The calibration test corpus includes known click tracks at 70, 80, 90, 100, 120, 128, 140 and 160 BPM. It also includes phase drift direction, a deadband, silence/noise rejection, low-confidence grids, missing reference decks and out-of-range tempo ratios.

**Training clarification:** BEATLOCK is deterministic DSP/control software, not a language model. It cannot be taught by a written prompt. Its equivalent of training is calibration and regression against labeled reference audio: expected BPM, beat timestamps, downbeat/bar markers and known drift. The next corpus must include real Hausa/Afrobeat, syncopation, sparse intros, vocals, live recordings, tempo changes, noisy recordings and half/double-time interpretations. Results must be checked by listening as well as numeric error.

## Drift correction

After SYNC, the selected follower can be monitored while both decks play and both grids remain reliable. A bounded outer loop samples the two Media3 playheads and applies a small temporary speed correction to the follower. A 0.015-beat deadband prevents constant tiny speed changes when the tracks are already sufficiently aligned.

This is a prototype only. Media3 playhead sampling is not sample-accurate. The production version must run the controller against the shared Oboe/AAudio output clock with finer time-stretch control and must be tested for audible flutter, speed pumping and stability.

## Licensing and reference links

- Serato Sync documentation: https://support.serato.com/hc/en-us/articles/18087141499151-Sync
- Serato Beat Sync documentation: https://support.serato.com/hc/en-us/articles/227627128-Beat-Sync
- Mixxx EngineSync developer guide: https://github.com/mixxxdj/mixxx/wiki/Developer-Guide-SyncLock
- Android Oboe low-latency guide: https://developer.android.com/games/sdk/oboe/low-latency-audio
- SoundTouch library: https://soundtouch.surina.net/

## Current status

Implemented: symmetric A-follows-B / B-follows-A decision logic, effective BPM ratio, rate-range validation, optional grid phase/bar seek calculation, PCM decode adapter, onset/autocorrelation BPM and beat-grid estimate, synthetic-click regression tests, and a bounded phase-drift correction loop.

Not implemented yet: spectral-flux analysis for complex material, verified downbeat editing, native pitch-preserving time-stretch, shared low-latency PCM mixing, sample-accurate phase correction and real-device listening tests.
