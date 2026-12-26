# Samsung Equalizer Widget

A lightweight 6x1 Android home-screen widget and companion app for switching Samsung SoundAlive equalizer presets directly from your launcher.

## Overview

The widget exposes six equalizer presets from Samsung SoundAlive (`com.sec.android.app.soundalive`):

- `Balanced` (`0`)
- `Bass boost` (`1`)
- `Smooth` (`2`)
- `Dynamic` (`3`)
- `Clear` (`4`)
- `Custom` (`5`)

Preset `6` (`Treble boost`) is intentionally omitted from the widget. If `Treble boost` or another external state is active in Samsung Equalizer, all six widget buttons render inactive rather than misreporting state.

## Features

- **One-tap preset selection and toggle-off**: Tap any preset to activate it, or tap an already-active non-`Balanced` preset again to return to `Balanced`.
- **Live external sync**: A `ContentObserver` in `MainActivity` and explicit refresh broadcasts keep the companion app and all pinned widgets synchronized with `SAContentProvider`.
- **Light and dark themes**: Material You / DayNight styling across `values/colors.xml` and `values-night/colors.xml`, with redundant active indicators (container tint, indicator bar, icon/label contrast) and TalkBack `contentDescription` states.
- **Minimal permissions**: Zero runtime or dangerous permissions, explicit non-exported `EqualizerModeSelectReceiver`, and immutable widget `PendingIntent`s.
- **Companion activity**: Displays the active mode, renders a live 6x1 widget preview, offers an **Add 6x1 Widget to Home Screen** (`requestPinAppWidget`) button, and provides a shortcut to **Open Samsung Equalizer**.

## Requirements

- Samsung Android device with SoundAlive (`content://com.sec.android.app.soundalive.compatibility.SAContentProvider`)
- Android 12 or newer (`minSdk = 31`, `targetSdk = 36`)
- JDK 17 and Android SDK (`compileSdk = 36`)

## Repository Layout

- `app/`: Application, widget provider (`EqualizerWidgetProvider`), SoundAlive gateway (`ContentResolverSoundAliveGateway`), unit tests, and resources (`widget_equalizer.xml`, `equalizer_widget_info.xml`).
- `functional/`: Self-instrumenting UI Automator module (`EqualizerWidgetFunctionalTest`) covering end-to-end launcher placement, mode transitions, external sync, cold start, upgrade, and desktop cleanup.
- `scripts/run_functional_test.sh`: Host-side runner orchestrating clean builds, pre-uninstall desktop widget cleanup, ADB installation, instrumentation execution, and timestamped artifact capture.
- `docs/functional-test-plan.md`: Functional and non-functional test plan, acceptance criteria, and platform fault recovery notes.

## Build and Verification

Build the app and self-instrumenting functional test APKs:

```bash
./gradlew :app:assembleDebug :functional:assembleDebug
```

Run the 21 offline JVM/Robolectric unit tests (`EqualizerControllerTest`, `ContentResolverSoundAliveGatewayTest`, `EqualizerWidgetProviderTest`):

```bash
./gradlew :app:testDebugUnitTest
```

Run the full physical-device functional suite over ADB:

```bash
./scripts/run_functional_test.sh --theme both --serial <device-id>
```

Optional runner flags:

- `--launcher <package>`: Override automatic default `HOME` launcher detection (defaults to Smart Launcher 6 `ginlemon.flowerfree`).
- `--skip-uninstall`: Preserve existing app installation and pinned widget for faster regression passes.

See [docs/functional-test-plan.md](docs/functional-test-plan.md) for the full test matrix and recovery playbook.

## Construction

Built using the **Google Antigravity CLI (`agy`)** with **Orchestrator (Neon)**, pairing **Gemini Neon (High)** for planning and primary reasoning with **Gemini Hydrogen (High)** and **Gemini Helium (High)** for execution.

## License

This project is licensed under the MIT License. See [LICENSE](LICENSE).
