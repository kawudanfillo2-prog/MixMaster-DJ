# MixMaster DJ — Android DJ app

Kotlin + Jetpack Compose Android project.

## Implemented so far
- Dark two-deck DJ interface.
- Separate Deck A and Deck B controls.
- Import a local audio file into either deck using Android's document picker.
- Independent play/pause for both decks using AndroidX Media3 ExoPlayer.
- Per-deck temporary cue point: SET CUE stores the current position; CUE returns to it.
- Per-deck 4-second loop toggle using the current playback position as loop start.
- Equal-power crossfader blends both decks more smoothly.
- Manual BPM target controls also adjust each deck's Media3 playback speed.
- Each deck's SYNC button applies the other deck's displayed BPM to its own playback speed (relative to a 120 BPM reference).
- Manual BPM controls and independent SYNC buttons (copy the other deck's displayed BPM).

## Current limitations
This is an early beta foundation, not yet a complete VirtualDJ replacement.
- BPM is currently manual; automatic BPM/key detection is not implemented.
- BPM is not yet automatically detected; the current tempo controls are manual estimates based on a 120 BPM reference.
- SYNC now changes playback speed as well as the displayed BPM, but does not yet detect the true source tempo, align beat phase/grid, or guarantee beat matching.
- The waveform display is a visual placeholder, not decoded audio waveform data.
- Advanced EQ, jog wheel, pitch bend, hot cues, FX, sampler, video mixing and recording are not implemented yet.
- The current basic cue and 4-second loop controls are implemented, but have not yet been device-tested.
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
