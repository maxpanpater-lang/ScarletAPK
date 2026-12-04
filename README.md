# Scarlett Studio

Android recorder and four-track looper for class-compliant USB audio interfaces such as the Focusrite Scarlett Solo (3rd Gen). Kotlin and Jetpack Compose, Android 10+.

- 48 kHz / PCM16 WAV: stereo, input 1, input 2 or separate mono files.
- USB monitoring is optional. Monitor tone and compression never affect the WAV.
- Foreground recording with a stop action; unfinished WAVs are not listed as completed takes.
- Four live loop pads, overdub, per-track gain/mute/solo, click and master volume.
- Play, share, save a copy or export a WAV as MP3. The original WAV is retained.
- Effects and mixer are separate: Effects processes recorder monitoring, Mixer controls looper playback.

## Build and verification

Install JDK 17, Android SDK 35 and Gradle 8.9, then run:

```bash
gradle :app:assembleDebug :app:testDebugUnitTest
```

Add `-PscarlettParallelPreview=true` to build a standalone preview that installs alongside the original app. It has a separate recordings library. Do not uninstall the original app to install a build signed with a different key; back up recordings first if migrating.

USB route, hardware channel mapping, monitoring latency and recording with the screen locked need a device check with a physical Scarlett interface. A passing emulator launch does not validate those behaviors.
