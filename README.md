# Piano Piano

Native Android (Kotlin + Jetpack Compose) beginner piano practice app that listens to your acoustic piano through your device microphone and gives real-time feedback on pitch, onset timing, and hold duration.

## Key Features

- **High-Accuracy Piano Microphone Engine**: Captures `48 kHz` audio (`PCM_FLOAT` with `PCM_16BIT` fallback and zero-blackout count-in transition) through a `55 Hz – 4.8 kHz` Butterworth biquad pre-filter and soft-knee limiter (preventing close-range clipping and keybed thumps), detects strikes via **SuperFlux** positive log-spectral flux + `21 ms` smooth RMS, and resolves single notes (`A1–C6`) via hybrid decimated YIN + harmonic odd/even verification or simultaneous chords (`C2–C6`) via 4×-decimated zero-padded 4096-FFT Klapuri smooth harmonic subtraction (`2.93 Hz/bin`).
- **Tuner-Grade Note Detection Test**: Open **Test Note Detection** in the menu drawer to view a live RMS trigger meter, detected note/chord readout with sub-cent frequency offset (`Hz` + `¢`), recent detected strikes, Sensitivity (`Low`/`Normal`/`High`), Mic Input (`Raw`/`Standard`), and noise-floor calibration.
- **Pitch, Rhythm & Hold Judging**: Scores each note in real time as `Perfect!`, `Too soon! (-ms)`, `Too late! (+ms)`, `Wrong: <note>`, `Too short!`, `Too long!`, or `Missed`, with anti-domino graze recovery, per-hand tracking, and a post-run accuracy scorecard.
- **One & Two-Hand Generated Drills**: Dynamically generates `4/4` drills across **Beginner** (`C4–E4` / `C3–E3`, 6–8 bars), **Intermediate** (`C4–G4` / `C3–G3`, 10–12 bars), and **Advanced** (`C4–C5` / `C3–C4`, 16–20 bars, auto-selecting **Two Hands Together**), with **Right Hand**, **Left Hand**, **Two Hands** (alternating bars), and **Together** (simultaneous) modes, plus one-tap **Next** continuous practice and XP leveling.
- **Grand Staff & Dual-Hand Visuals**: Renders Treble, Bass, or linked Grand Staff notation with `R` / `L` markers on clefs and noteheads, vertical chord connectors, and dual-colored 2-octave (`C3`–`C5`) keyboard highlighting.
- **English or Solfege Note Names**: Switch between `C, D, E` and `Do, Re, Mi` across the staff, keyboard guide, and live feedback.
- **Built-In Low-Latency Preview Synth**: Preview any drill (**Listen**) and follow along on the 2-octave (`C3`–`C5`) visual keyboard guide.
- **Offline & Private**: Zero accounts, ads, or network calls. Microphone audio is processed strictly on-device in memory.

## Building & Testing

```sh
./gradlew :app:testDebugUnitTest :app:lintRelease :app:assembleDebug
```

See [docs/GOOGLE_PLAY.md](docs/GOOGLE_PLAY.md) for Internal Testing opt-in links and CI/CD release pipeline details.
