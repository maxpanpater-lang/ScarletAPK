# Scarlett Studio

**Record, monitor, and build loops on Android with a USB audio interface.** Scarlett Studio is designed for class-compliant interfaces such as the Focusrite Scarlett Solo (3rd Gen). It runs on Android 10 and newer.

<p align="center">
  <img src="docs/scarlett-studio-recorder.png" width="360" alt="Scarlett Studio recorder in standby, showing the timer, record button, dual input meters, and USB routing controls">
</p>

<p align="center"><sub>Recorder screen rendered from the Android UI with no USB interface connected.</sub></p>

## What you can do

- **Record:** Capture 48 kHz, 16-bit WAV in stereo, from either input alone, or as two separate mono files. Keep recording with the screen locked and finish from the recording notification.
- **Monitor:** Listen through the USB interface with optional tilt EQ, compression, and a metronome. These affect what you hear, not the WAV.
- **Loop:** Build up to four tracks, overdub a track without mixing the others into it, and adjust levels, mute, or solo each track.
- **Keep your takes:** Play, share, or save a copy of a recording. Export MP3 when needed without replacing the original WAV.

## Get the APK

Open the [Android APK workflow](https://github.com/maxpanpater-lang/ScarletAPK/actions/workflows/android.yml), choose a successful run on `main`, and download **Scarlett-Recorder-APK** from **Artifacts**. Extract the ZIP to get the APK.

## Build and test

Use JDK 17, Android SDK 35, and Gradle 8.9:

```bash
gradle :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Add `-PscarlettParallelPreview=true` to install a preview alongside the original app. The preview has a separate recordings library. Back up your takes before migrating between builds with different signing keys.

**Automated tests** cover WAV finalization, write failures and slow storage, mono and stereo MP3 export, overdub isolation, loop alignment, stereo metronome timing, and clean effects bypass.

**Hardware smoke test** (Android phone + Scarlett Solo):

1. Make short takes in Stereo, In 1, In 2, and Split. Play them back to check the left/right channel mapping.
2. Start a take with USB monitoring on, toggle monitoring during the take, and check that the recorded WAV stays clean.
3. Start recording, lock the screen, then stop from the notification. Confirm the WAV plays and contains the full take.
4. Unplug USB during a short take. Verify the app reports the interruption and that any saved audio plays up to that point.

USB routing, latency, and screen-lock behavior depend on the phone and interface. A passing build is not a substitute for these hardware checks.
