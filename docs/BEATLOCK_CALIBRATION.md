# BEATLOCK calibration gate

This document defines the minimum evidence required before calling the sync engine production-ready.

## What “training” means here

BEATLOCK is a deterministic audio-analysis and control system, not an AI model. It is not trained through prompts. We calibrate it using labeled audio fixtures and regression tests. Each fixture has an expected BPM, beat timestamps, downbeat/bar position and, where applicable, an injected phase error.

## Current automated fixture set

The Android unit tests currently generate controlled click tracks at:

| Tempo | Purpose |
|---:|---|
| 70 BPM | Lower supported range and non-round beat period |
| 80 BPM | Standard slower dance pulse |
| 90 BPM | Fractional beat period |
| 100 BPM | Common reference tempo |
| 120 BPM | Common reference tempo |
| 128 BPM | Common club tempo |
| 140 BPM | Fast dance tempo |
| 160 BPM | Double-time/harmonic ambiguity case |

Additional tests cover silence/white-noise rejection, BPM half-time ambiguity, stale grids, both SYNC directions, missing reference decks, illegal rate ratios, follower-ahead/follower-behind correction and the drift deadband.

These fixtures check algorithm regressions. They are not a substitute for testing real songs.

## Required real-audio corpus before release

Build a licensed local test set containing:
- Hausa music and contemporary Arewa/Afrobeat rhythms.
- Afrobeat, amapiano, hip-hop, EDM and common 4/4 dance styles.
- Syncopated kick/snare patterns, swung percussion and sparse introductions.
- Vocal-heavy tracks, long pads, quiet intros and loud fills.
- Live recordings and songs with changing tempo.
- Tracks where 70/140, 75/150 or 80/160 BPM interpretations are both plausible.

For every file, record reference BPM, beat timestamps, downbeat, meter and whether the tempo is constant or variable. Have at least two human listeners verify ambiguous cases before putting them in the gold set.

## Release gates

Do not label full BEATLOCK as certified until:
1. BPM estimates remain within the agreed tolerance on the gold set.
2. Beat phase error is below the agreed audio tolerance at the start of a mix.
3. Downbeat/bar alignment is correct, or the app clearly reports beat-only lock.
4. False lock rate on silence, speech-only clips and ambiguous material is acceptably low.
5. The two decks do not drift audibly during a several-minute mix.
6. There are no audible clicks, gaps, buffer underruns or pitch artefacts on supported Android devices.
7. Automated CI tests pass, followed by manual headphone/speaker listening tests.

## Current status

The automated synthetic fixtures are now part of the repo. The BPM detector is still an initial mono-energy-onset/autocorrelation estimator; its half/double-time selector has been improved, but real-genre accuracy is not yet verified. The Media3 playback-speed backend changes both tempo and pitch and is temporary. Production audio needs a shared Oboe/AAudio output clock plus a pitch-preserving time-stretch stage such as SoundTouch, subject to license review.

A test passing on a click track means only that the implementation passes that synthetic case. It does not prove that every Hausa song or commercially released track will be analyzed correctly.
