# Equalizer Widget Comprehensive Functional Test Plan

## 1. Purpose, Scope, and System Under Test

This test plan defines the end-to-end physical-device functional and non-functional verification suite for the **Equalizer Widget** (`com.jkhines.equalizer`), using a self-instrumenting `:functional` test module orchestrated by `scripts/run_functional_test.sh`.

### 1.1 System Under Test (SUT)

- **Application package**: `com.jkhines.equalizer`
- **Test APKs**:
  - Existing unit/device integration test package: `com.jkhines.equalizer.test`
  - Proposed self-instrumenting functional test APK (`:functional`): `com.jkhines.equalizer.functional`
- **Reference target device**: Samsung Galaxy S23 Ultra (`SM-S918U`, Android 17 / SDK 37, One UI 9.0, `1080x2316 @ 450dpi`)
- **Primary home-screen launcher**: Smart Launcher 6 (`ginlemon.flowerfree`, verified home component `ginlemon.flowerfree/ginlemon.flower.HomeScreen` and pin-request activity `ginlemon.flowerfree/ginlemon.flower.pinrequests.PinRequestHandlerActivity`, auto-detected via default `HOME` launcher resolution with `--launcher <package>` override)
- **Samsung SoundAlive integration**:
  - Authority: `com.sec.android.app.soundalive.compatibility.SAContentProvider`
  - URI: `content://com.sec.android.app.soundalive.compatibility.SAContentProvider`
  - Key: `EQUALIZER_PRESET_INDEX`
  - Query projection: `arrayOf("EQUALIZER_PRESET_INDEX")`, reading integer cursor column `"Result"`
  - Write path: `acquireUnstableContentProviderClient(PROVIDER_URI)?.use { it.insert(PROVIDER_URI, values) != null } ?: false`

### 1.2 Supported Equalizer Modes vs. Omitted Preset

`EqualizerMode` exposes six user-facing modes on a 6x1 home-screen widget and omits preset `6` (`Treble boost`, verified in `/system/priv-app/SoundAlive_C/SoundAlive_C.apk`):

| `EqualizerMode` Enum | `presetIndex` | Visible Label | Widget View IDs (Button / Icon / Label / Indicator) |
| --- | --- | --- | --- |
| `BALANCED` | `0` | `Balanced` | `btn_balanced` / `icon_balanced` / `label_balanced` / `indicator_balanced` |
| `BASS_BOOST` | `1` | `Bass boost` | `btn_bass_boost` / `icon_bass_boost` / `label_bass_boost` / `indicator_bass_boost` |
| `SMOOTH` | `2` | `Smooth` | `btn_smooth` / `icon_smooth` / `label_smooth` / `indicator_smooth` |
| `DYNAMIC` | `3` | `Dynamic` | `btn_dynamic` / `icon_dynamic` / `label_dynamic` / `indicator_dynamic` |
| `CLEAR` | `4` | `Clear` | `btn_clear` / `icon_clear` / `label_clear` / `indicator_clear` |
| `CUSTOM` | `5` | `Custom` | `btn_custom` / `icon_custom` / `label_custom` / `indicator_custom` |
| *(Omitted)* | `6` | `Treble boost` | Not present in `widget_equalizer.xml` |

### 1.3 Key Application Components

- `EqualizerWidgetProvider` & `EqualizerModeSelectReceiver`:
  - `ACTION_SELECT_MODE = "com.jkhines.equalizer.ACTION_SELECT_MODE"`
  - `EXTRA_PRESET_INDEX = "com.jkhines.equalizer.EXTRA_PRESET_INDEX"`
  - `EqualizerWidgetProvider` handles `APPWIDGET_UPDATE`, `onAppWidgetOptionsChanged`, and `Intent.ACTION_MY_PACKAGE_REPLACED`
  - `EqualizerModeSelectReceiver` (`android:exported="false"`) handles `ACTION_SELECT_MODE` from widget `PendingIntent`s
  - Refreshes all instances via `EqualizerWidgetProvider.refreshAllWidgets(this, activeMode)`
  - Displays Toast `@string/error_update_failed` (`"Could not update Samsung Equalizer"`) only when `applied == false`
- `MainActivity`:
  - Views: `title_text`, `subtitle_text`, `status_text` (`"Active mode: %1$s"` or `"Active mode: Other (Treble boost or unavailable)"`), `widget_preview_container` (`68dp` height), `btn_add_widget` (`"Add 6x1 Widget to Home Screen"`), `btn_open_samsung_eq` (`"Open Samsung Equalizer"`)
  - Launches Samsung Equalizer via `ComponentName("com.sec.android.app.soundalive", "com.sec.android.app.soundalive.activity.EqualizerActivity")`
  - Requests widget placement via `AppWidgetManager.requestPinAppWidget(provider, extras, null)` with `EXTRA_APPWIDGET_PREVIEW`
  - Observes `PROVIDER_URI` with a `ContentObserver` registered in `onStart()` and unregistered in `onStop()`
- Widget metadata (`res/xml/equalizer_widget_info.xml`):
  - `targetCellWidth="6"`, `targetCellHeight="1"`
  - `minWidth="300dp"`, `minHeight="40dp"`
  - `minResizeWidth="180dp"`, `minResizeHeight="40dp"`
  - `maxResizeWidth="540dp"`, `maxResizeHeight="120dp"`
  - `resizeMode="horizontal|vertical"`, `widgetCategory="home_screen"`, `updatePeriodMillis="1800000"`
  - `initialLayout="@layout/widget_equalizer"`, `previewLayout="@layout/widget_equalizer_preview"`, `previewImage="@drawable/widget_preview"`

### 1.4 Relationship to Offline Unit & Component Tests

The functional plan complements (and gates on) the existing 21 offline JVM/Robolectric unit tests (`EqualizerControllerTest`, `ContentResolverSoundAliveGatewayTest`, `EqualizerWidgetProviderTest`) and `SoundAliveDeviceIntegrationTest`. Unit tests cover pure controller logic and mocked `ContentResolver` seams; this plan tests real Binder IPC with `SAContentProvider`, real `AppWidgetHost` rendering in Smart Launcher 6, cold-start process creation, upgrades, and system UI behavior on hardware.

---

## 2. Test Harness & Execution Architecture

End-to-end physical-device testing uses a standalone `:functional` instrumentation module orchestrated by a shell runner script.

### 2.1 Self-Instrumenting `:functional` Gradle Module

Configured in `functional/build.gradle.kts`:

- **Plugin**: `com.android.test`
- **Target**: `targetProjectPath = ":app"`
- **Self-instrumenting flag**: `experimentalProperties["android.experimental.self-instrumenting"] = true`
- **Why self-instrumenting**: Running tests in `com.jkhines.equalizer.functional` instead of inside `com.jkhines.equalizer` ensures the instrumentation process is **not killed** when the test suite runs `adb shell am force-stop com.jkhines.equalizer`, simulates `adb install -r` upgrades, or verifies cold-start widget taps.
- **Dependencies**:
  - `androidx.test.ext:junit:1.3.0`
  - `androidx.test:runner:1.7.0`
  - `androidx.test.uiautomator:uiautomator:2.3.0`

### 2.2 Runner Script (`scripts/run_functional_test.sh`)

Orchestration and artifact collection in `scripts/run_functional_test.sh`:

1. **CLI flags**:
   - `--theme light|dark|both` (default `light`, running the secondary dark pass only if the light pass succeeds)
   - `--skip-uninstall` (optional; preserves existing pinned widget for quick regression loops, disallowed in release sign-off)
   - `--serial <id>` / `ANDROID_SERIAL` (targets a specific attached device)
   - `--launcher <package>` (optional; overrides default `HOME` launcher resolution, which defaults to Smart Launcher 6 `ginlemon.flowerfree`)
2. **Pre-flight checks**:
   - Verify required binaries (`adb`, `rg`, `timeout`)
   - Verify `adb devices` has **exactly one** ready `device` matching `--serial` (or fail cleanly)
   - Resolve the active default `HOME` launcher (or honor `--launcher`), confirm it is installed (Smart Launcher 6 `ginlemon.flowerfree` by default), and verify `SAContentProvider` reachable via `adb shell content query --uri content://com.sec.android.app.soundalive.compatibility.SAContentProvider --projection EQUALIZER_PRESET_INDEX` (retrying up to 3 times across cold wakeups)
   - Check audio route (`dumpsys audio` / Bluetooth A2DP state) and fail or explicitly flag if in-sync Galaxy Buds are connected (see Fault F3)
3. **Timestamped artifact directory**:
   - `OUT_DIR="${REPO_ROOT}/app/build/reports/functional/${STAMP}"`
   - Holds `instrumentation.txt`, `logcat.txt`, `trace.log`, `appwidget_before.txt`, `appwidget_after.txt`, `failures/`, `screen.png`, and `ui.xml`
4. **Device state snapshot & `trap cleanup EXIT`**:
   - Record initial `EQUALIZER_PRESET_INDEX` (`0..6`), UI night mode (`cmd uimode night`), font scale (`settings get system font_scale`), and `dumpsys appwidget` state before modifying anything
   - On any exit (pass, fail, or Ctrl+C), restore initial preset index, night mode, font scale, stop background `adb logcat`, pull device failure artifacts, capture final `screencap` + `uiautomator dump` (`screen.png`, `ui.xml`), and clean up temporary files
5. **Clean build, widget cleanup, & clean install**:
   - Assemble `:app:assembleDebug` and `:functional:assembleDebug` cleanly (supporting optional `OFFLINE_GRADLE`, `GRADLE_CACHE_DIR`, and `M2_REPO_DIR` environment overrides under `$HOME` when running offline):
     ```bash
     ./gradlew :app:assembleDebug :functional:assembleDebug --no-daemon
     ```
   - Unless `--skip-uninstall` is passed, run `EqualizerWidgetFunctionalTest#cleanupAllWidgets` before `adb uninstall` so Smart Launcher 6 desktop slots and `ErrorWidgetGridModel` placeholders are removed from the home grid cleanly, then uninstall `com.jkhines.equalizer`, `com.jkhines.equalizer.test`, and `com.jkhines.equalizer.functional` (`|| true`), and install `:app` and `:functional` APKs cleanly.
   - Inside `allJourneys` (`finally` cleanup) and host-side `run_theme_pass`, enforce that exactly 1 functional `Equalizer (6x1)` widget remains on the home screen with 0 duplicate widgets and 0 broken placeholder cards.
6. **Logging & execution**:
   - Clear device log buffer (`adb logcat -c`) and stream `adb logcat -v threadtime > "${OUT_DIR}/logcat.txt"` in background
   - Execute `timeout 15m adb shell am instrument -w -r -e class com.jkhines.equalizer.functional.EqualizerWidgetFunctionalTest com.jkhines.equalizer.functional/androidx.test.runner.AndroidJUnitRunner | tee "${OUT_DIR}/instrumentation.txt"`
7. **Deterministic pass/fail gate**:
   - Confirm `^OK \(1 test\)$` in `instrumentation.txt`
   - Parse `journey.start`, `journey.pass`, and `journey.failed` markers and print per-journey summary

### 2.3 Journey Wrapper & Triple-Layer Verification

Implemented in `EqualizerWidgetFunctionalTest.kt`:

- Single `@Test fun allJourneys()` orchestrates sequential `journey("<id>_<name>") { ... }` blocks and collects failures in `journeyFailures` so later independent journeys still run, failing at the end if any journey failed.
- Always wraps the test body in `try { ... } finally { restoreDefaultBalancedPreset() }`.
- On any journey failure, captures `device.takeScreenshot` and `device.dumpWindowHierarchy` into `getExternalFilesDir("functional-failures")`.
- **Triple-layer state assertion** after every mode-selection interaction:
  1. **Provider truth**: Query `content://com.sec.android.app.soundalive.compatibility.SAContentProvider` (`projection = ["EQUALIZER_PRESET_INDEX"]`, column `"Result"`) matches expected index `0..5`.
  2. **System DSP log truth**: `logcat` contains all three fresh log events emitted after the action timestamp:
     - `SAContentProvider: insert() : content value is EQUALIZER_PRESET_INDEX=<N>`
     - `SAContentProvider: insertForEqualizerPreset() : inserted preset is <N>`
     - `SoundAliveWrapper: setEqualizer() : preset is <name> (<N>), levels for 9 bands are ...` (or `SoundAlive_Interface_a64: Set_USER_EQ()` when switching to/via `Custom`)
  3. **Widget UI & accessibility truth**: Home-screen `UiObject2` / `uiautomator dump` shows expected `content-desc` (`"Balanced, active"`, `"<Mode>, active. Tap to disable and return to Balanced"`, or `"<Mode>, inactive. Tap to enable"`), active indicator visibility/bounds, and zero unexpected Toast (`"Could not update Samsung Equalizer"`).

---

## 3. Functional Test Journeys (J1–J9)

### J1: Clean Uninstall, Clean Reinstall, and Initial Provisioning
- **Objective**: Verify clean removal leaves no stale app/widget state and fresh APK install registers metadata and defaults cleanly.
- **Preconditions**: Attached device unlocked, USB debugging active, prior installation possibly present.
- **Steps**:
  1. Capture initial `dumpsys appwidget` and `pm list packages com.jkhines.equalizer`.
  2. Execute `adb uninstall com.jkhines.equalizer` (ignoring absence on clean device).
  3. Verify `pm path com.jkhines.equalizer` returns empty, and `dumpsys appwidget` contains zero bound widget IDs for `com.jkhines.equalizer`.
  4. Verify Smart Launcher 6 home screen no longer hosts an orphaned `Equalizer (6x1)` widget or `ErrorWidgetGridModel` placeholder card (removed via long-press `"Remove widget"` + `"OK"` before uninstall in `cleanupAllWidgets`).
  5. Install fresh debug APK (`adb install <apk>`).
  6. Run `dumpsys appwidget` and `pm dump com.jkhines.equalizer`.
- **Expected Results**:
  - `pm path com.jkhines.equalizer` returns valid APK path after install.
  - `AppWidgetProviderInfo` registers `label = "Equalizer (6x1)"`, `targetCellWidth = 6`, `targetCellHeight = 1`, `minWidth = 300dp`, `minHeight = 40dp`, `resizeMode = horizontal|vertical`.
  - Zero dangerous permissions granted or requested.

### J2: Companion `MainActivity`, Preview Fidelity, and SoundAlive Deep Link
- **Objective**: Verify companion configuration/launcher activity displays live state, 6x1 preview, and deep link to Samsung Equalizer.
- **Preconditions**: J1 completed; `EQUALIZER_PRESET_INDEX` initialized to `0` (`Balanced`).
- **Steps**:
  1. Launch `com.jkhines.equalizer/.MainActivity` via `am start`.
  2. Assert visibility and text of `title_text`, `subtitle_text`, `status_text` (`"Active mode: Balanced"`), `widget_preview_container`, `btn_add_widget` (`"Add 6x1 Widget to Home Screen"`), and `btn_open_samsung_eq` (`"Open Samsung Equalizer"`).
  3. Verify `widget_preview_container` renders all 6 mode segments (`Balanced`, `Bass boost`, `Smooth`, `Dynamic`, `Clear`, `Custom`) and excludes `Treble boost`.
  4. Tap `btn_open_samsung_eq`.
  5. Assert foreground package/activity transitions to `com.sec.android.app.soundalive/com.sec.android.app.soundalive.activity.EqualizerActivity`.
  6. Navigate back to `MainActivity`.
- **Expected Results**:
  - All views visible without truncation or overlap.
  - Samsung Equalizer opens cleanly without `ActivityNotFoundException`.
  - Returning to `MainActivity` keeps `ContentObserver` active (`onStart()`).

### J3: Smart Launcher 6 6x1 Widget Placement Flows (Automatic Pin + Manual Picker)
- **Objective**: Verify both supported placement paths onto Smart Launcher 6 (`ginlemon.flowerfree`) and validate the post-placement widget dimensions, center-hub Page Manager swipe discovery, and host binding.
- **Preconditions**: J2 passed; Smart Launcher 6 (or the `--launcher` override) is the active default `HOME` launcher.
- **Steps**:
  1. In `MainActivity`, tap `btn_add_widget` (`"Add 6x1 Widget to Home Screen"`).
  2. Verify the launcher's `requestPinAppWidget` confirmation dialog opens showing the `"Equalizer (6x1)"` widget preview (or binds directly).
  3. **Sub-path A (Primary - Automatic)**: Confirm placement inside `PinRequestHandlerActivity` via `"Add automatically"` / standard positive button (`Add`, `Add widget`, `OK`, `Place`, `Confirm`, or `android:id/button1`). Desktop focus is verified via `dumpsys window displays` against `ginlemon.flowerfree/ginlemon.flower.HomeScreen`.
  4. Return to home screen (`KEYCODE_HOME`) and inspect `dumpsys appwidget` plus `uiautomator dump`. Locate the widget using center-hub Page Manager search (checking Home, right pages, returning to Home, then left pages).
  5. **Sub-path B (Secondary - Launcher Picker)**: Long-press an empty space on Smart Launcher 6 -> open **Add widget** picker -> locate `"Equalizer (6x1)"` under Equalizer Widget -> place second instance (or replace after removing instance 1) on an empty 6x1 row outside Widget Stacks / Pop-up Widgets, verifying `widget_preview` renders properly.
  6. Clean up any extra widget instances and placeholders so exactly one functional 6x1 Equalizer Widget remains on the home screen (`boundIds.size == 1`, verified again at the end of the suite and in `run_functional_test.sh`).
- **Expected Results**:
  - `dumpsys appwidget` lists an active `appWidgetId` bound to `ginlemon.flowerfree` host with `com.jkhines.equalizer/.EqualizerWidgetProvider`.
  - Rendered widget spans 6 columns by 1 row (`btn_balanced` through `btn_custom` visible horizontally in order).
  - Verify Fault F1 status: `HostId{...pkg:ginlemon.flowerfree}` has live callbacks (if `callbacks=null` appears, execute recovery playbook Step R1 before J4).

### J4: Enabling All 6 Equalizer Modes from Balanced
- **Objective**: Verify tapping each of the 6 widget buttons enables the corresponding SoundAlive preset and updates UI/TalkBack semantics.
- **Preconditions**: Single 6x1 Equalizer Widget on Smart Launcher 6 home screen; starting preset `0` (`Balanced`).
- **Steps**:
  1. For each mode in order (`BASS_BOOST(1)`, `SMOOTH(2)`, `DYNAMIC(3)`, `CLEAR(4)`, `CUSTOM(5)`, returning to `BALANCED(0)` or tapping `btn_balanced` explicitly):
     - Tap `btn_<mode>` on the Smart Launcher 6 home screen.
     - Wait up to `1500ms` for widget/provider sync.
     - Run triple-layer verification (Section 2.3).
  2. Verify `status_text` in `MainActivity` matches `"Active mode: <Label>"` when spot-checked.
- **Expected Results**:
  - Every tap triggers `ACTION_SELECT_MODE` with matching `EXTRA_PRESET_INDEX`.
  - `SAContentProvider` returns `0..5` accurately for all 6 modes.
  - `SoundAliveWrapper: setEqualizer()` logs confirm DSP preset change; no `"Could not update Samsung Equalizer"` Toast appears.
  - Active button updates its `contentDescription` (`"<Mode>, active. Tap to disable and return to Balanced"` for `1..5`, `"Balanced, active"` for `0`) and displays active pill/indicator styling while the other 5 show inactive state.

### J5: Disabling Active Mode (Toggle-Off to Balanced) and Balanced Idempotency
- **Objective**: Verify tapping an already-active non-Balanced mode disables it by returning to `Balanced (0)`, and tapping active `Balanced` remains idempotent.
- **Preconditions**: J4 passed; widget visible on home screen.
- **Steps**:
  1. For each non-Balanced mode (`1..5`):
     - Tap `btn_<mode>` to enable (`preset == N`).
     - Tap `btn_<mode>` a second time while active.
     - Assert `SAContentProvider` resets to `0` (`Balanced`), `SoundAliveWrapper` logs `Balanced (0)`, and `btn_balanced` reports `"Balanced, active"` while `btn_<mode>` reports `"<Mode>, inactive. Tap to enable"`.
  2. With `Balanced (0)` active, tap `btn_balanced` again.
- **Expected Results**:
  - Every active mode `1..5` toggles back to `0` (`Balanced`) on second tap.
  - Tapping active `Balanced` keeps `preset == 0` with no error Toast and consistent active visual state.

### J6: Complete 30-Edge Directed Mode Transition Matrix
- **Objective**: Verify direct switching between every ordered pair of distinct modes `(from, to)` where `from != to` (6 × 5 = 30 edges) without needing to toggle off first.
- **Preconditions**: J5 passed; preset initialized to `0`.
- **Steps**:
  1. Traverse an Eulerian / full pairwise sequence covering all 30 directed pairs `(A -> B)` across `{0, 1, 2, 3, 4, 5}` (6 modes × 5 other targets).
  2. For each transition `A -> B`:
     - Pre-condition assert `SAContentProvider == A.presetIndex`.
     - Tap `btn_<B>`.
     - Assert `SAContentProvider == B.presetIndex`, `SoundAliveWrapper` / `SAContentProvider` insert log reflects `B`, `btn_<B>` is active, and `btn_<A>` is inactive.
- **Expected Results**:
  - 30/30 directed transitions succeed on first tap with zero missed updates, zero stale indicators, and zero `ERROR_UPDATE_FAILED` Toasts.

### J7: External SoundAlive Sync (`ContentObserver`) & Omitted `Treble boost (6)` Behavior
- **Objective**: Verify widget and `MainActivity` stay synchronized when Samsung SoundAlive changes outside the widget, including handling omitted preset `6` (`Treble boost`).
- **Preconditions**: Widget placed on home screen; `MainActivity` test step checks live observer.
- **Steps**:
  1. From widget, select `Smooth (2)`.
  2. Open `MainActivity` and verify `status_text == "Active mode: Smooth"`.
  3. Launch Samsung Equalizer (`btn_open_samsung_eq` or `am start -n com.sec.android.app.soundalive/com.sec.android.app.soundalive.activity.EqualizerActivity`) and change preset to `Treble boost` (index `6`), or write `EQUALIZER_PRESET_INDEX=6` via SoundAlive UI/provider.
  4. Return to `MainActivity` and verify `status_text` displays `"Active mode: Other (Treble boost or unavailable)"` via `ContentObserver` (`PROVIDER_URI`).
  5. Navigate to Smart Launcher 6 home screen (`KEYCODE_HOME`) and inspect the 6x1 widget: all 6 buttons (`Balanced`..`Custom`) must be inactive (none highlighted as active), with `Treble boost` absent.
  6. Tap `btn_dynamic` on the widget; verify preset changes cleanly from `6` -> `3` (`Dynamic`) and updates UI to Dynamic active.
  7. In Samsung Equalizer UI, switch from `Dynamic (3)` to `Bass boost (1)` while `MainActivity` was paused/resumed, and verify `MainActivity` refreshes to `"Active mode: Bass boost"` and triggers `EqualizerWidgetProvider.refreshAllWidgets`.
- **Expected Results**:
  - `Treble boost (6)` is never shown as a widget button and never falsely highlights `Balanced` or another mode.
  - External changes propagate to `MainActivity` immediately on `ContentObserver` notification and push widget refresh via `refreshAllWidgets`.

### J8: Process Death, In-Place Upgrade (`adb install -r`), Rotation, and Clean Uninstall
- **Objective**: Verify reliability across cold starts, app upgrades, configuration changes, and clean teardown.
- **Preconditions**: Widget bound on Smart Launcher 6; preset set to `Clear (4)`.
- **Steps**:
  1. **Cold-start tap**: Run `adb shell am kill --user 0 com.jkhines.equalizer` (since Android 15+/17 `am force-stop` sets `FLAG_STOPPED` and replaces widgets with a system `package android` masked placeholder until the app is manually reopened). Confirm `pidof com.jkhines.equalizer` is empty. Tap `btn_custom` on home screen. Assert process starts cleanly, `SAContentProvider` updates to `5` (`Custom`), and widget shows Custom active.
  2. **In-place upgrade**: Run `adb install -r <debug-apk>`. Trigger `ACTION_MY_PACKAGE_REPLACED` / verify `AppWidgetProvider` preserves bound widget ID and active `Custom (5)` highlight without requiring re-placement.
  3. **Orientation / Resize check**: Rotate `MainActivity` (`landscape` <-> `portrait`) and confirm zero layout clipping (`btn_add_widget`, `btn_open_samsung_eq`, `widget_preview_container` scrollable/visible). On home screen (if launcher rotation enabled) or via `onAppWidgetOptionsChanged`, confirm widget adapts cleanly within `180dp..540dp` × `40dp..120dp`.
  4. **Clean uninstall & clean reinstall verification (host-side)**: Enforced by `scripts/run_functional_test.sh` (`verify_clean_uninstall`) before each theme pass (`light` and `dark`), uninstalling `com.jkhines.equalizer`, asserting zero residuals in `pm path` and `dumpsys appwidget`, then reinstalling fresh and re-pinning in J3 so `:functional` instrumentation targeting `:app` is not terminated mid-run.
- **Expected Results**:
  - Cold-start widget tap completes end-to-end without dropping the `PendingIntent` broadcast.
  - `adb install -r` retains widget placement and mode state.
  - Zero crashes or leaked windows on rotation; clean uninstall leaves zero residual package or `SAContentProvider` corruption.

### J9: Concurrency, Rapid Tapping, Malformed Extras, and Boundary Behavior
- **Objective**: Verify robustness under rapid multi-tap input and invalid broadcast extras, paired with the offline unit boundary checks.
- **Preconditions**: Widget placed; preset at `0`.
- **Steps**:
  1. **Rapid tap burst**: Inject 10 rapid taps alternating across `btn_bass_boost`, `btn_smooth`, `btn_dynamic`, `btn_clear`, `btn_custom` within `~2s` (`< 200ms` spacing). Wait `1500ms` to settle.
  2. Assert final `SAContentProvider` index **exactly matches** the `active` mode shown by the widget (no UI/provider split-brain).
  3. **Invalid extra guard**: Send explicit `ACTION_SELECT_MODE` broadcast (or verify unit + exported=false/receiver security boundary):
     - Confirm `EqualizerWidgetProvider` / `ACTION_SELECT_MODE` behavior rejects/ignores out-of-range preset indices (`-1`, `6`, `99`) without crashing `com.jkhines.equalizer` (paired with `EqualizerWidgetProviderTest` + `EqualizerControllerTest`).
  4. **Offline unit suite gate**: Verify all 21 tests in `EqualizerControllerTest`, `ContentResolverSoundAliveGatewayTest`, and `EqualizerWidgetProviderTest` pass.
- **Expected Results**:
  - Final settled UI and `SAContentProvider` index are 100% consistent after rapid tap bursts.
  - Zero uncaught exceptions or `FATAL EXCEPTION` in `logcat.txt`.

---

## 4. Non-Functional Test Matrix & Acceptance Criteria

| Category | Test Method & Device Settings | Quantitative Pass Criteria |
| --- | --- | --- |
| **Visual Design & Material You (Light & Dark)** | Execute full UI check under `cmd uimode night no` (Light) and `cmd uimode night yes` (Dark); inspect captured `screen.png` for home widget and `MainActivity`. | Active pill, icon tint, label color, and bottom/active indicator clearly distinguish active vs. inactive modes in both Light (`values/colors.xml`) and Dark (`values-night/colors.xml`) themes. |
| **Font Scaling & Truncation** | Set `settings put system font_scale 1.0` and `1.3`; capture `uiautomator dump` + screenshots of widget and `MainActivity`. | Zero clipped/cut-off button labels (`Balanced`, `Bass boost`, `Smooth`, `Dynamic`, `Clear`, `Custom`) at `1.0`; graceful 1-2 line wrapping/ellipsizing without overlapping icons at `1.3`. |
| **Touch Target Size (Usability)** | Measure rendered bounds of `btn_balanced..btn_custom` and `btn_add_widget` / `btn_open_samsung_eq` in `ui.xml` (`1080x2316 @ 450dpi`, `1dp = 2.8125px`). | Widget height >= `40dp` (`~113px` min), preferred 6x1 slot `>= 48dp` (`~135px`) height, each of 6 segments horizontally evenly spaced (`~160-180px` wide >= `48dp`). |
| **Color-Blind / Redundant Visual Cues** | Inspect active vs. inactive segment properties in XML/screenshot. | Active state conveys selection redundantly (both container fill/tint AND active indicator view `indicator_<mode>` + distinct icon/text contrast), not hue alone. |
| **Color Contrast (Accessibility)** | Verify foreground text/icon colors against active pill and widget card background in Light & Dark palettes. | Text (`label_<mode>`, `status_text`) achieves `>= 4.5:1` contrast ratio; icons and active indicator achieve `>= 3.0:1`. |
| **TalkBack / Accessibility Semantics** | Inspect `content-desc` on all 6 widget buttons across active/inactive states in `ui.xml`. | Active `Balanced` = `"Balanced, active"`; active other = `"<Mode>, active. Tap to disable and return to Balanced"`; inactive = `"<Mode>, inactive. Tap to enable"`. Focus order is left-to-right `0..5`. |
| **Latency (Warm Tap)** | Parse delta between `InputDispatcher` / `ACTION_SELECT_MODE` dispatch and `AppWidgetManager.updateAppWidget()` + `SAContentProvider: insertForEqualizerPreset()` in `logcat.txt`. | **Warm tap** <= `250ms` (p95 across J6 30 transitions); user-visible widget update <= `500ms`. |
| **Latency (Cold Start & Activity)** | Measure `am force-stop` tap-to-insert latency (J8) and `am start -W com.jkhines.equalizer/.MainActivity` `TotalTime`. | **Cold-start widget tap** <= `1000ms`; **`MainActivity` launch (`TotalTime`)** <= `750ms`. |
| **Stability, Memory & Leaks** | After J6 (30+ transitions) and repeated `MainActivity` start/stop cycles, inspect `logcat.txt` and `dumpsys meminfo com.jkhines.equalizer`. | Zero `FATAL EXCEPTION`, zero `ANR in com.jkhines.equalizer`, zero leaked `ContentObserver` warnings (`onStop()` unregisters cleanly), zero held `WakeLock`s. |
| **Security & Permissions** | Inspect `dumpsys package com.jkhines.equalizer` and widget `PendingIntent` flags. | Zero runtime/dangerous permissions declared or granted; `PendingIntent` uses `FLAG_IMMUTABLE`; mode-selection receiver (`EqualizerModeSelectReceiver`) is `exported="false"`. |

---

## 5. Known Platform Faults & Recovery Playbook

Before altering app code on a device failure, match `logcat.txt` / `dumpsys` symptoms against the known platform faults below.

| Fault ID | Signature / Symptom | Root Cause (Observed on Reference Device) | Recovery / Test Handling |
| --- | --- | --- | --- |
| **F1: Launcher `AppWidgetHost` Dead Callbacks** | Tapping widget updates `SAContentProvider` and logs `AppWidgetManager.updateAppWidget() appWidgetIds = [<id>]`, **but home-screen widget visuals do not change**. `dumpsys appwidget` shows `HostId{...pkg:<launcherPackage>}` followed by `callbacks=null` and `Stop listening : HostId{...}`. | The active launcher host (generic across third-party launchers including Smart Launcher 6 `ginlemon.flowerfree`, previously observed on Action Launcher) stopped its `AppWidgetHost` callback listener. App `EqualizerWidgetProvider` is working normally. | **Recovery R1**: Execute `adb shell am force-stop <launcherPackage>` and press `KEYCODE_HOME` so the launcher re-calls `startListening()`, then re-verify widget visual update. Do **not** misattribute this as an Equalizer app bug; record host `callbacks=null` state in `appwidget_after.txt`. |
| **F2: Smart Launcher 6 Pin-Dialog / Widget-Placement Variance (and Historical Action Launcher Drag Bug)** | `requestPinAppWidget` confirmation button wording varies across launcher versions, or Samsung widgets prompt `"Complete the widget configuration"` / get altered inside Smart Launcher Widget Stacks or Pop-up Widgets. Running `adb uninstall` without first removing Smart Launcher widgets leaves `ErrorWidgetGridModel` restore placeholders (`ginlemon.flowerfree:id/fixButtonCompact`) in `SuperGrid` that auto-rebind or accumulate across runs. (Historically, Action Launcher's `AddItemActivity` manual long-press drag triggered `input_cancel`.) | Launcher-specific `requestPinAppWidget` dialog handling and `SuperGrid` widget persistence differ across third-party launchers. | **Recovery R2**: Verified on the reference device using `PinRequestHandlerActivity` confirmation matching (`Add automatically` or positive button) plus pre-uninstall `cleanupAllWidgets` (`"Remove widget"` -> `"OK"`), keeping 1 functional widget and 0 placeholders after test completion. |
| **F3: Samsung Galaxy Buds In-Sync EQ Bypass** | `SAContentProvider` updates `EQUALIZER_PRESET_INDEX`, but `logcat` prints `EffectManager: setEffectEqualizerPreset() : earbuds are connected, so bypass processing` (`audio_path = 2`, `f() == 1`). | Paired Samsung Galaxy Buds in-sync mode overrides phone SoundAlive equalizer output routing. | **Recovery R3**: Pre-flight checks audio routing (`dumpsys audio`); if in-sync Buds are connected, disconnect/disable Buds or mark DSP audio-output check as bypassed per environment policy rather than failing widget/provider tests. |
| **F4: Android 15+/17 `am force-stop` Widget Masking** | Immediately after `adb shell am force-stop com.jkhines.equalizer`, `AppWidgetServiceImpl` logs `Trying to notify widget update for package android with widget id: <id>` and the widget UI is masked/unclickable until the app is opened again. | Starting on Android 15+ (observed on Android 17 / SDK 37), force-stopping an app places the package in `FLAG_STOPPED`, masking its app widgets behind a system `package android` placeholder. | **Recovery R4**: Use `am kill --user 0 com.jkhines.equalizer` in automated cold-start tests (which kills the process without setting `FLAG_STOPPED`), and run clean `uninstall` checks host-side via `scripts/run_functional_test.sh` before each instrumentation pass. |
| **F5: Android 17 `pm install -r` Broadcast Cancellation Race** | During in-place `pm install -r`, `AppWidgetServiceImpl` handles `PACKAGE_ADDED` (clearing cached widget `RemoteViews` to `initialLayout`), then async `ActivityManager: Force stopping com.jkhines.equalizer ... pkg removed` fires immediately afterward and cancels in-flight `APPWIDGET_UPDATE` / `MY_PACKAGE_REPLACED` broadcasts. | OS `PackageManager` / `ActivityManager` post-install `forceStopPackage("pkg removed")` timing race observed on the reference device. `EqualizerWidgetProvider` never starts and widgets stay stuck on static `initialLayout`. | **Recovery R5**: When `logcat` strictly confirms `Updates all providers with com.jkhines.equalizer` followed by `Force stopping com.jkhines.equalizer ... pkg removed` with zero subsequent `updateAppWidget()` calls, re-dispatch `APPWIDGET_UPDATE` to `EqualizerWidgetProvider` with the bound widget IDs and re-verify `CUSTOM (5)` highlight. |

---

## 6. Execution Runbook, Evidence Report, and Requirements Traceability

### 6.1 Execution Order

1. **Offline Gate** (local host, no device mutation):
   - Run the 21 offline JVM/Robolectric unit tests and verify 21/21 pass.
2. **Primary Physical-Device Pass (Light Theme)**:
   - Run `./scripts/run_functional_test.sh --theme light --serial <device-id>` on the attached target device.
   - Confirm exit status `0`, `OK (1 test)` in `instrumentation.txt`, zero entries in `journeyFailures`, and all artifacts saved under `app/build/reports/functional/<stamp>/`.
3. **Secondary Physical-Device Pass (Dark Theme + `font_scale=1.3` spot check)**:
   - Only after Light theme passes cleanly, run `./scripts/run_functional_test.sh --theme dark` to validate `values-night/colors.xml` rendering, contrast, and non-truncation.
4. **Evidence Review & Reporting**:
   - Inspect `instrumentation.txt`, `logcat.txt`, `appwidget_after.txt`, `screen.png`, and `ui.xml` before signing off.

### 6.2 Required Evidence Report Format

Every test run produces a concise 5-point report:

1. **Overall Status**: Clean pass (`OK (1 test)` across all J1–J9) or fail, plus theme/font variants executed.
2. **Failed Journey & Root Cause**: Name of any failed journey (`journey.failed`), assertion/stack trace, and whether matched to Fault F1/F2/F3 or an app defect.
3. **Artifact Directory**: Exact path to `app/build/reports/functional/<stamp>/` containing `instrumentation.txt`, `logcat.txt`, `screen.png`, `ui.xml`, `appwidget_before.txt`, `appwidget_after.txt`, and any `failures/` captures.
4. **Positive Stage Evidence**: Recorded `SAContentProvider` indices (`0..5`, `6`), `SoundAliveWrapper: setEqualizer()` log matches, warm/cold latency metrics, and screenshot/UI dump verification across all 6 modes and 30 directed transitions.
5. **Source Integrity Confirmation**: Explicit confirmation of whether any application or test source files were modified during the test pass (release sign-off runs require zero uncommitted test-bypass edits).

### 6.3 Requirements Traceability Matrix

| Requirement | Covered By | Primary Verification Signal |
| --- | --- | --- |
| Clean uninstall & clean install lifecycle | J1, J8 | `pm path`, `dumpsys appwidget` zero residuals -> clean binding |
| 6x1 Smart Launcher 6 widget geometry & pin flow | J2, J3 | `targetCellWidth=6`, `targetCellHeight=1`, `requestPinAppWidget` confirmation, **Add widget** picker |
| Enable all 6 modes (`Balanced`, `Bass boost`, `Smooth`, `Dynamic`, `Clear`, `Custom`) | J4 | `SAContentProvider` `0..5` + `SoundAliveWrapper` logs + widget `content-desc` |
| Omit `Treble boost (6)` & sync external changes | J2, J7 | Absent from XML/UI; preset `6` leaves all 6 buttons inactive; `ContentObserver` sync |
| Disable active mode back to `Balanced (0)` | J5 | Second tap on `1..5` sets index `0`; `Balanced` second tap idempotent |
| Direct switch between all mode pairs | J6 | All 30 directed edges `(A -> B)` pass sequentially |
| Process death, upgrade (`install -r`), rotation | J8 | Cold `force-stop` tap succeeds; `install -r` preserves widget ID & active state |
| Concurrency & malformed extra safety | J9 | Rapid tap final UI == provider index; invalid indices ignored cleanly |
| Usability, a11y, themes, latency, stability, security | Section 4 | Contrast, `>=48dp` targets, redundant cues, TalkBack strings, <=250ms warm tap, 0 ANRs/crashes |
