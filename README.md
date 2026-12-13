# MixMaster DJ — Android starter

A Kotlin + Jetpack Compose foundation for the MixMaster DJ Android app.

## Current status
- Initial Android project structure.
- Dark VirtualDJ-inspired two-deck interface.
- Separate Deck A / Deck B SYNC buttons.
- Demo BPM state: tapping A SYNC copies Deck B BPM to A; tapping B SYNC copies A BPM to B.
- Basic mixer, crossfader control, and demo music-library rows.

## Important
This is the **first UI prototype**, not a finished DJ application. The displayed waveform and track rows are placeholders. Real audio playback, file import, waveform decoding, beat-grid analysis, BPM/key detection, time-stretching, low-latency mixing, cue/loop, effects, and recording still need implementation and device testing.

## Build
Open this folder in Android Studio (JDK 17 recommended), allow Gradle sync, then run the `app` configuration on an Android device/emulator.

## Planned architecture
1. Android media picker and local music library.
2. Native low-latency audio layer (AAudio/Oboe) for two simultaneous decks.
3. Analysis pipeline for BPM, beat positions, waveform and musical key.
4. BEATLOCK sync: align beat phase and time-stretch one deck to the target deck's tempo.
5. Mixer: gain, EQ, filters, crossfader, cue monitoring and meters.
6. Performance tools: jog wheel, pitch, hot cues, loops, sampler, FX and recording.
