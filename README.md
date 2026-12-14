# MixMaster DJ — Android DJ app

Kotlin + Jetpack Compose Android project.

## BEATLOCK: intended behavior

- Pressing **SYNC on Deck A** makes A follow B.
- Pressing **SYNC on Deck B** makes B follow A.
- The selected follower changes its playback-rate multiplier to match the leader's effective BPM.
- When both beat grids are trustworthy, BEATLOCK also aligns fractional beat phase and bar position.
- When grid confidence is not sufficient, the app may match tempo only and must not label the result as full Beat Lock.
- If the reference deck, BPM, or allowable tempo range is invalid, the engine refuses to guess.

## Current implemented features

- Dark two-deck Compose interface.
- Import a local audio file into either deck using Android's document picker.
- Independent play/pause, seek, temporary cue point and 4-second loop controls.
- Equal-power crossfader with independent per-deck channel gain controls.
- Original MixMaster DJ vector launcher logo and branded Android app label.
- Actual 128-bin waveform preview from decoded PCM, with beat-grid and downbeat markers for the first analyzed window.
- Bounded decoder supports both 16-bit integer PCM and 32-bit float PCM output from Android MediaCodec.
- Live player playhead sampling when SYNC is pressed, avoiding stale UI position values for the initial phase calculation.
- Audio decoding through Android MediaExtractor/MediaCodec for the initial BPM/beat-grid estimate.
- Independent Deck A / Deck B SYNC buttons.
- Tempo ratio calculation, phase/bar alignment when grids pass confidence checks, and a bounded phase-drift follower controller with a small deadband.
- Harmonic-aware BPM candidate selection to reduce half-time/double-time misclassification.

## Calibration and verification

BEATLOCK is deterministic DSP/control software, not a conversational AI model. It is not trained by adding instructions to it. It is calibrated and validated against known audio fixtures: tempos across the supported range, half/double-time patterns, offset downbeats, noise, syncopation and drift cases.

The current regression suite includes synthetic click tracks across 70–160 BPM and phase-drift direction/deadband checks. This is a calibration baseline, not proof of professional-grade performance on every real track. Real Hausa/Afrobeat recordings, live recordings, changing tempos, intros/outros, vocals and syncopated percussion still need a larger reference corpus and listening tests.

See [docs/BEATLOCK_CALIBRATION.md](docs/BEATLOCK_CALIBRATION.md) for the calibration set and release gates.

See [docs/AUDIO_ENGINE_ARCHITECTURE.md](docs/AUDIO_ENGINE_ARCHITECTURE.md) for the chosen shared-clock Oboe mixer architecture and staged native audio migration.

## Audio-engine decision

BEATLOCK follows the established DJ leader/follower pattern: one deck is the reference, and the deck whose SYNC button was pressed follows its tempo and beat-grid phase. Serato documents the same user-visible distinction between tempo-only sync and beat sync with grid/bar alignment; Mixxx publishes an open EngineSync master/follower architecture. MixMaster's Kotlin engine is independently written and does not copy their source code.

The current Media3 playback backend is an early prototype. The production target is:
- **Oboe/AAudio** for a shared, low-latency Android audio output clock.
- **SoundTouch** or another properly evaluated time-stretch processor for tempo changes that preserve musical pitch.
- A single PCM mixer clock for both decks, with per-deck gain/EQ and an equal-power crossfader.

Before bundling SoundTouch, review its LGPL obligations and provide the corresponding notices/source access required for distribution. Do not mistake simple Media3 playback-speed changes for final pitch-preserving DJ time-stretch.

## Not yet complete

- Full native Oboe/AAudio shared-clock mixer.
- Production pitch-preserving time-stretch.
- A professionally validated spectral-flux beat tracker and user-editable beat/downbeat grid.
- Accurate beat waveform rendering.
- Sample-accurate continuous phase correction and real-device listening tests.
- Full EQ/filter, jog wheel, pitch bend, hot cues, FX, sampler, recording and video mixing.

## Build

Open the project in Android Studio with JDK 17 and Android SDK 35 installed. Let Gradle sync, then run the `app` configuration on a real Android device or emulator.

See [docs/BEATLOCK_DESIGN.md](docs/BEATLOCK_DESIGN.md) for the architecture and audio-engine choices.
