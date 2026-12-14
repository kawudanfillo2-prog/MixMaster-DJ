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

This mirrors established DJ concepts: Serato Smart/Beat Sync aligns tempo and beat-grid/bar position, while Traktor distinguishes Beat Sync (tempo + phase) from Tempo Sync (tempo only). Mixxx publishes an open EngineSync design with an explicit leader and synchronized followers. BEATLOCK implements its own clean Kotlin coordinator; it does not copy source code from these products.

## Control flow

1. User presses one deck's SYNC button.
2. That deck becomes the follower; the opposite deck is the reference leader.
3. Read the source BPM and the current playback-rate multiplier of both tracks.
4. Compute the leader's effective BPM and the follower playback-rate ratio.
5. Reject the request when the required ratio is outside the configured pitch/time-stretch range.
6. If both decks have reliable grids, calculate a follower seek point that matches the leader's fractional beat phase and beat-in-bar.
7. Apply the returned speed/time-stretch and optional seek through the audio backend.
8. Keep monitoring phase drift; apply small corrections without repeatedly jumping the playhead.

## Important audio-engine boundary

The existing Media3 playback path can apply a playback-speed ratio and seek. That is useful for proving tempo control, but it is not yet a finished professional DJ audio engine: Media3's simple speed control is not the final pitch-preserving time-stretch path, and the current project does not yet generate genuine beat grids. A future native audio mixer must decode both tracks to PCM and mix them on one low-latency output clock.

## Analysis and DSP candidates

- **Beat analysis:** aubio provides onset, tempo-tracking and beat-detection algorithms. Its GPL-3.0-or-later licence must be reviewed against the intended distribution model before it is bundled.
- **Time stretching:** SoundTouch supports tempo change while maintaining original pitch, and is LGPL-2.1. Its Android/native integration and notices must be validated before release.
- **Low-latency output:** Android recommends Oboe for low-latency native audio. Its callback must avoid file I/O, blocking locks, memory allocation and heavy analysis.
- **Reference architecture:** Mixxx's EngineSync is a useful public design reference for master/follower state and beat-distance propagation. Mixxx is GPLv2; no Mixxx source code is copied into this repository.

## Test and calibration plan ("training")

BEATLOCK is deterministic DSP/control software, not a conversational AI model. It is not trained by typing instructions into it. It is calibrated and validated against a reference audio corpus:

1. Include metronome/drum-loop fixtures at known tempos (including 70, 80, 90, 100, 120, 128, 140 and 160 BPM).
2. Include half-time/double-time ambiguity, syncopated Afrobeat/Hausa rhythms, sparse intros, vocals, live recordings and tempo drift.
3. Record expected beat timestamps and downbeat/bar markers.
4. Measure BPM error, beat-time error, phase error, false lock rate and audio glitches.
5. Do not enable the full Beat Lock button state until analysis confidence and phase-error thresholds pass.
6. Run regression tests after every change to beat detection, time-stretch and phase control.

## Current implementation status

- Implemented: symmetric A-follows-B / B-follows-A decision logic, effective BPM ratio, rate-range validation, optional grid phase/bar seek calculation, an initial PCM energy-onset/autocorrelation BPM + beat-phase estimator, and synthetic-click regression tests.
- Not implemented yet: decoding imported audio files to PCM and connecting the analyzer to the import flow, stronger spectral-flux/tempo-hypothesis handling for complex genres, user-editable/downbeat-correction UI, native pitch-preserving time stretch, shared low-latency PCM mixer, continuous phase-drift correction, and device listening tests.
- The UI currently uses the manual BPM controls as temporary inputs. Until automatic analysis is integrated, the app can only perform tempo-only sync and must disclose that beat phase is not yet locked.

## Continuous phase-drift correction

After a valid SYNC press, the currently selected follower can be monitored while both decks play and both beat grids remain reliable. The first Android integration samples the two Media3 playheads every 500 ms and applies a small bounded speed trim to the follower (maximum ±2%, targeting correction over eight beats). A positive phase error means the follower is ahead and is slowed; a negative error means it is behind and is gently sped up.

This is a prototype outer loop, not the final professional sync clock. Media3 playhead sampling is not sample-accurate, and the production version should run the controller against a shared Oboe/AAudio output clock with finer time-stretch control. It must be tested for audible flutter, speed pumping and stability before release.
