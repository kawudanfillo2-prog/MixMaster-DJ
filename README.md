# MixMaster DJ — Android DJ app

Kotlin + Jetpack Compose Android project.

## Implemented so far
- Dark two-deck DJ interface.
- Separate Deck A and Deck B controls.
- Import a local audio file into either deck using Android's document picker.
- Independent play/pause for both decks using AndroidX Media3 ExoPlayer.
- Basic crossfader controls the relative volume of Deck A and Deck B.
- Manual BPM controls and independent SYNC buttons (copy the other deck's displayed BPM).

## Current limitations
This is an early beta foundation, not yet a complete VirtualDJ replacement.
- BPM is currently manual; automatic BPM/key detection is not implemented.
- SYNC currently copies the BPM value only. It does not yet align beat phase/grid or time-stretch audio.
- The waveform display is a visual placeholder, not decoded audio waveform data.
- EQ knobs, jog wheel, cue, loops, hot cues, FX, sampler, video mixing and recording are not implemented yet.
- Device testing and Gradle build verification are still required.

## Build
Open the project in Android Studio with JDK 17 and Android SDK 35 installed. Let Gradle sync, then run the `app` configuration on an Android device or emulator.

## Roadmap
1. Verify dual-deck playback on real Android devices and improve audio focus/latency.
2. Decode audio metadata and generate real waveform data.
3. Add BPM detection and beat-grid estimation.
4. Implement phase-aware BEATLOCK sync and tempo time-stretching.
5. Add jog wheel, pitch bend, cue, loops, EQ/filter, FX, sampler and recording.
6. Add video playback/mixing and a searchable local media library.
