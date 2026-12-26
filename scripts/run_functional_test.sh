#!/usr/bin/env bash
set -Eeuo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
APP_PACKAGE="com.jkhines.equalizer"
UNIT_TEST_PACKAGE="${APP_PACKAGE}.test"
FUNC_PACKAGE="${APP_PACKAGE}.functional"
TEST_CLASS="${FUNC_PACKAGE}.EqualizerWidgetFunctionalTest"
TEST_METHOD="allJourneys"
RUNNER="${FUNC_PACKAGE}/androidx.test.runner.AndroidJUnitRunner"
DEFAULT_LAUNCHER_PACKAGE="ginlemon.flowerfree"
LAUNCHER_PACKAGE=""
LAUNCHER_COMPONENT=""
PROVIDER_URI="content://com.sec.android.app.soundalive.compatibility.SAContentProvider"
PROVIDER_KEY="EQUALIZER_PRESET_INDEX"

STAMP="$(date +%Y%m%d-%H%M%S)"
OUT_DIR="${REPO_ROOT}/app/build/reports/functional/${STAMP}"
APP_APK="${REPO_ROOT}/app/build/outputs/apk/debug/app-debug.apk"
FUNC_APK="${REPO_ROOT}/functional/build/outputs/apk/debug/functional-debug.apk"
DEVICE_TMP_APK="/data/local/tmp/equalizer-debug.apk"

GRADLE_CACHE_DIR="${GRADLE_CACHE_DIR:-${HOME}/.gradle/caches}"
M2_REPO_DIR="${M2_REPO_DIR:-${HOME}/.m2/repository}"
OFFLINE_GRADLE="${OFFLINE_GRADLE:-$(compgen -G "${HOME}/.gradle/wrapper/dists/gradle-8.13-bin/*/gradle-8.13/bin/gradle" | head -n 1 || true)}"

THEME_ARG="light"
SKIP_UNINSTALL="false"
ADB=(adb)
LOGCAT_PID=""
INITIAL_PRESET_INDEX="0"
INITIAL_NIGHT_MODE=""
INITIAL_FONT_SCALE="1.0"
CLEANUP_RAN="false"

usage() {
  echo "Usage: $0 [--theme light|dark|both] [--skip-uninstall] [--serial <device-id>] [--launcher <package>]" >&2
  exit 2
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --theme)
      THEME_ARG="${2:-}"
      if [[ "${THEME_ARG}" != "light" && "${THEME_ARG}" != "dark" && "${THEME_ARG}" != "both" ]]; then
        usage
      fi
      shift 2
      ;;
    --skip-uninstall)
      SKIP_UNINSTALL="true"
      shift
      ;;
    --serial)
      ANDROID_SERIAL="${2:?--serial requires a device serial}"
      shift 2
      ;;
    --launcher)
      LAUNCHER_PACKAGE="${2:?--launcher requires a package name}"
      shift 2
      ;;
    *)
      usage
      ;;
  esac
done

if [[ -n "${ANDROID_SERIAL:-}" ]]; then
  ADB+=(-s "${ANDROID_SERIAL}")
fi

require_command() {
  if ! command -v "$1" >/dev/null 2>&1; then
    echo "Error: '$1' is required but was not found in PATH." >&2
    exit 1
  fi
}

resolve_launcher() {
  local resolved_component
  resolved_component="$("${ADB[@]}" shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null | tr -d '\r' | awk 'NF { line=$0 } END { print line }' || true)"

  if [[ -n "${resolved_component}" && "${resolved_component}" == */* ]]; then
    local resolved_pkg="${resolved_component%%/*}"
    local resolved_cls="${resolved_component#*/}"
    if [[ "${resolved_cls}" == .* ]]; then
      resolved_component="${resolved_pkg}/${resolved_pkg}${resolved_cls}"
    fi
    if [[ -z "${LAUNCHER_PACKAGE}" ]]; then
      if [[ "${resolved_pkg}" == "android" ]]; then
        echo "Error: no default home launcher is selected (system chooser active). Set Smart Launcher 6 (${DEFAULT_LAUNCHER_PACKAGE}) as the default home app or pass --launcher <package>." >&2
        exit 1
      fi
      LAUNCHER_PACKAGE="${resolved_pkg}"
    fi
  elif [[ -z "${LAUNCHER_PACKAGE}" ]]; then
    LAUNCHER_PACKAGE="${DEFAULT_LAUNCHER_PACKAGE}"
  fi

  if [[ "${resolved_component}" == "${LAUNCHER_PACKAGE}/"* ]]; then
    LAUNCHER_COMPONENT="${resolved_component}"
  else
    LAUNCHER_COMPONENT=""
  fi

  if ! "${ADB[@]}" shell pm path "${LAUNCHER_PACKAGE}" >/dev/null 2>&1; then
    echo "Error: Launcher (${LAUNCHER_PACKAGE}) is not installed on device." >&2
    exit 1
  fi

  echo "Detected launcher: ${LAUNCHER_PACKAGE} (${LAUNCHER_COMPONENT:-unresolved-activity})"
}

check_device() {
  if [[ -n "${ANDROID_SERIAL:-}" ]]; then
    if ! adb devices | awk -v serial="${ANDROID_SERIAL}" 'NR > 1 && $1 == serial && $2 == "device" { found=1 } END { exit !found }'; then
      echo "Error: requested device '${ANDROID_SERIAL}' is not attached and ready." >&2
      exit 1
    fi
  else
    local count
    count="$(adb devices | awk 'NR > 1 && $2 == "device" { count++ } END { print count + 0 }')"
    if [[ "${count}" -ne 1 ]]; then
      echo "Error: expected exactly one ready Android device, found ${count}." >&2
      exit 1
    fi
  fi

  local wakefulness
  wakefulness="$("${ADB[@]}" shell dumpsys power | rg -m 1 'mWakefulness=' || true)"
  if [[ "${wakefulness}" != *"Awake"* ]]; then
    "${ADB[@]}" shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1 || true
    sleep 1
  fi

  resolve_launcher

  local provider_out=""
  local attempt
  for attempt in 1 2 3; do
    provider_out="$("${ADB[@]}" shell content query --uri "${PROVIDER_URI}" --projection "${PROVIDER_KEY}" 2>&1 || true)"
    if [[ "${provider_out}" == *"Result="* ]]; then
      break
    fi
    sleep 1
  done
  if [[ "${provider_out}" != *"Result="* ]]; then
    echo "Error: SoundAlive SAContentProvider is not queryable: ${provider_out}" >&2
    exit 1
  fi

  local audio_out
  audio_out="$("${ADB[@]}" shell dumpsys audio | rg -i -m 5 'BluetoothA2dp|WEARABLE_HEADSET|Buds' || true)"
  if [[ -n "${audio_out}" ]]; then
    echo "Pre-flight notice: Bluetooth/wearable audio state detected (Fault F3 earbuds bypass possible if Buds are actively connected):"
    echo "${audio_out}"
  fi
}

run_gradle() {
  if [[ -n "${OFFLINE_GRADLE}" && -x "${OFFLINE_GRADLE}" && -d "${GRADLE_CACHE_DIR}" && -d "${M2_REPO_DIR}" ]]; then
    GRADLE_USER_HOME=/tmp/gradle-home \
      GRADLE_RO_DEP_CACHE="${GRADLE_CACHE_DIR}" \
      "${OFFLINE_GRADLE}" -p "${REPO_ROOT}" "$@" \
      --offline --no-daemon -Drobolectric.offline=true -Drobolectric.dependency.dir="${M2_REPO_DIR}"
  else
    "${REPO_ROOT}/gradlew" -p "${REPO_ROOT}" "$@" --no-daemon
  fi
}

stop_logcat() {
  if [[ -n "${LOGCAT_PID}" ]]; then
    kill "${LOGCAT_PID}" 2>/dev/null || true
    wait "${LOGCAT_PID}" 2>/dev/null || true
    LOGCAT_PID=""
  fi
}

restore_device_state() {
  if [[ -n "${INITIAL_NIGHT_MODE}" ]]; then
    "${ADB[@]}" shell cmd uimode night "${INITIAL_NIGHT_MODE}" >/dev/null 2>&1 || true
  fi
  if [[ -n "${INITIAL_FONT_SCALE}" ]]; then
    "${ADB[@]}" shell settings put system font_scale "${INITIAL_FONT_SCALE}" >/dev/null 2>&1 || true
  fi
  if [[ -n "${INITIAL_PRESET_INDEX}" ]]; then
    "${ADB[@]}" shell content insert --uri "${PROVIDER_URI}" --bind "${PROVIDER_KEY}:i:${INITIAL_PRESET_INDEX}" >/dev/null 2>&1 || true
  fi
  "${ADB[@]}" shell rm -f "${DEVICE_TMP_APK}" >/dev/null 2>&1 || true
}

cleanup() {
  local status=$?
  if [[ "${CLEANUP_RAN}" == "true" ]]; then
    exit "${status}"
  fi
  CLEANUP_RAN="true"
  trap - EXIT
  stop_logcat
  restore_device_state
  "${ADB[@]}" shell dumpsys appwidget > "${OUT_DIR}/appwidget_after.txt" 2>/dev/null || true
  "${ADB[@]}" exec-out screencap -p > "${OUT_DIR}/screen.png" 2>/dev/null || true
  "${ADB[@]}" exec-out uiautomator dump --compressed /dev/tty > "${OUT_DIR}/ui.xml" 2>/dev/null || true
  "${ADB[@]}" pull "/sdcard/Android/data/${FUNC_PACKAGE}/files/functional-failures" "${OUT_DIR}/failures" >/dev/null 2>&1 || true
  "${ADB[@]}" pull "/sdcard/Android/data/${FUNC_PACKAGE}/files/functional-artifacts" "${OUT_DIR}/artifacts" >/dev/null 2>&1 || true

  echo
  echo "Functional test artifacts: ${OUT_DIR}"
  exit "${status}"
}

snapshot_initial_state() {
  local query_out
  query_out="$("${ADB[@]}" shell content query --uri "${PROVIDER_URI}" --projection "${PROVIDER_KEY}" 2>/dev/null || true)"
  INITIAL_PRESET_INDEX="$(echo "${query_out}" | rg -o 'Result=[0-9]+' | head -n 1 | cut -d= -f2 || echo 0)"
  if [[ -z "${INITIAL_PRESET_INDEX}" ]]; then
    INITIAL_PRESET_INDEX="0"
  fi

  local night_out
  night_out="$("${ADB[@]}" shell cmd uimode night 2>/dev/null || true)"
  if [[ "${night_out}" == *"yes"* ]]; then
    INITIAL_NIGHT_MODE="yes"
  else
    INITIAL_NIGHT_MODE="no"
  fi

  INITIAL_FONT_SCALE="$("${ADB[@]}" shell settings get system font_scale 2>/dev/null | tr -d '\r' || echo 1.0)"
  if [[ -z "${INITIAL_FONT_SCALE}" || "${INITIAL_FONT_SCALE}" == "null" ]]; then
    INITIAL_FONT_SCALE="1.0"
  fi

  "${ADB[@]}" shell dumpsys appwidget > "${OUT_DIR}/appwidget_before.txt" || true
  echo "Initial snapshot: preset=${INITIAL_PRESET_INDEX} night=${INITIAL_NIGHT_MODE} font_scale=${INITIAL_FONT_SCALE}"
}

verify_clean_uninstall() {
  "${ADB[@]}" uninstall "${APP_PACKAGE}" >/dev/null 2>&1 || true
  "${ADB[@]}" uninstall "${UNIT_TEST_PACKAGE}" >/dev/null 2>&1 || true
  "${ADB[@]}" uninstall "${FUNC_PACKAGE}" >/dev/null 2>&1 || true

  local remaining_path
  remaining_path="$("${ADB[@]}" shell pm path "${APP_PACKAGE}" 2>/dev/null | tr -d '\r' || true)"
  if [[ -n "${remaining_path}" ]]; then
    echo "Error: ${APP_PACKAGE} still present after uninstall: ${remaining_path}" >&2
    exit 1
  fi

  local bound_widgets
  bound_widgets="$("${ADB[@]}" shell dumpsys appwidget | tr -d '\r' | sed -n '/^Widgets:/,/^Hosts:/p' | rg "${APP_PACKAGE}/${APP_PACKAGE}\.EqualizerWidgetProvider" || true)"
  if [[ -n "${bound_widgets}" ]]; then
    echo "Error: bound widgets remain after uninstall: ${bound_widgets}" >&2
    exit 1
  fi
}

cleanup_widgets_before_uninstall() {
  local has_app has_bound has_placeholder
  has_app="$("${ADB[@]}" shell pm path "${APP_PACKAGE}" 2>/dev/null | tr -d '\r' || true)"
  has_bound="$("${ADB[@]}" shell dumpsys appwidget | tr -d '\r' | sed -n '/^Widgets:/,/^Hosts:/p' | rg "${APP_PACKAGE}/${APP_PACKAGE}\.EqualizerWidgetProvider" || true)"
  has_placeholder="$("${ADB[@]}" exec-out uiautomator dump --compressed /dev/tty 2>/dev/null | rg "${LAUNCHER_PACKAGE}:id/fixButtonCompact" || true)"
  if [[ -z "${has_app}" && -z "${has_bound}" && -z "${has_placeholder}" ]]; then
    return 0
  fi

  echo "Cleaning existing Equalizer desktop widgets/placeholders before uninstall..."
  if [[ -z "${has_app}" ]]; then
    "${ADB[@]}" install -r "${APP_APK}" >/dev/null
  fi
  "${ADB[@]}" install -r "${FUNC_APK}" >/dev/null

  local cleanup_args=(
    -e class "${TEST_CLASS}#cleanupAllWidgets"
    -e launcherPackage "${LAUNCHER_PACKAGE}"
  )
  if [[ -n "${LAUNCHER_COMPONENT}" ]]; then
    cleanup_args+=(-e launcherComponent "${LAUNCHER_COMPONENT}")
  fi

  local cleanup_out
  cleanup_out="$(timeout 3m "${ADB[@]}" shell am instrument -w -r "${cleanup_args[@]}" "${RUNNER}")"
  if ! grep -q '^OK (1 test)$' <<< "${cleanup_out}"; then
    echo "Error: pre-uninstall widget cleanup failed:" >&2
    echo "${cleanup_out}" >&2
    exit 1
  fi
}

run_theme_pass() {
  local theme="$1"
  local pass_dir="${OUT_DIR}/${theme}"
  mkdir -p "${pass_dir}"

  echo
  echo "=== Running functional pass: theme=${theme} ==="
  if [[ "${theme}" == "dark" ]]; then
    "${ADB[@]}" shell cmd uimode night yes >/dev/null
  else
    "${ADB[@]}" shell cmd uimode night no >/dev/null
  fi
  sleep 1

  if [[ "${SKIP_UNINSTALL}" != "true" ]]; then
    cleanup_widgets_before_uninstall
    verify_clean_uninstall
  else
    "${ADB[@]}" uninstall "${FUNC_PACKAGE}" >/dev/null 2>&1 || true
  fi

  "${ADB[@]}" install -r "${APP_APK}"
  "${ADB[@]}" install -r "${FUNC_APK}"
  "${ADB[@]}" push "${APP_APK}" "${DEVICE_TMP_APK}" >/dev/null

  "${ADB[@]}" logcat -c
  "${ADB[@]}" logcat -v threadtime > "${pass_dir}/logcat.txt" &
  LOGCAT_PID=$!

  local instrument_args=(
    -e class "${TEST_CLASS}#${TEST_METHOD}"
    -e theme "${theme}"
    -e skipUninstall "${SKIP_UNINSTALL}"
    -e launcherPackage "${LAUNCHER_PACKAGE}"
  )
  if [[ -n "${LAUNCHER_COMPONENT}" ]]; then
    instrument_args+=(-e launcherComponent "${LAUNCHER_COMPONENT}")
  fi

  set +e
  timeout 15m "${ADB[@]}" shell am instrument -w -r \
    "${instrument_args[@]}" \
    "${RUNNER}" | tee "${pass_dir}/instrumentation.txt"
  local instrument_status=${PIPESTATUS[0]}
  set -e

  stop_logcat
  rg 'EqualizerFunctional|SAContentProvider|SoundAliveWrapper|SoundAlive_Interface_a64|EffectManager|InputDispatcher' \
    "${pass_dir}/logcat.txt" > "${pass_dir}/trace.log" || true
  "${ADB[@]}" shell dumpsys appwidget > "${pass_dir}/appwidget_after.txt" || true
  "${ADB[@]}" pull "/sdcard/Android/data/${FUNC_PACKAGE}/files/functional-failures" "${pass_dir}/failures" >/dev/null 2>&1 || true
  "${ADB[@]}" pull "/sdcard/Android/data/${FUNC_PACKAGE}/files/functional-artifacts" "${pass_dir}/artifacts" >/dev/null 2>&1 || true

  echo "Journey results (${theme}):"
  rg -o 'journey\.(pass|failed) name=.*' "${pass_dir}/trace.log" || true

  if [[ "${instrument_status}" -ne 0 ]] || ! rg -q '^OK \(1 test\)$' "${pass_dir}/instrumentation.txt"; then
    echo "Functional pass (${theme}) FAILED." >&2
    return 1
  fi

  local final_widget_count
  final_widget_count="$(sed -n '/^Widgets:/,/^Hosts:/p' "${pass_dir}/appwidget_after.txt" | awk -v pkg="${LAUNCHER_PACKAGE}" -v cmp="${APP_PACKAGE}/${APP_PACKAGE}.EqualizerWidgetProvider" '
    /host=HostId/ { is_launcher = (index($0, pkg) > 0) }
    /provider=ProviderId/ { if (is_launcher && index($0, cmp) > 0) count++ }
    END { print count + 0 }
  ')"
  if [[ "${final_widget_count}" -ne 1 ]]; then
    echo "Error: expected exactly 1 Equalizer widget bound to ${LAUNCHER_PACKAGE}, found ${final_widget_count}." >&2
    return 1
  fi

  echo "Functional pass (${theme}) PASSED (1 live widget bound to ${LAUNCHER_PACKAGE})."
}

require_command adb
require_command rg
require_command timeout

mkdir -p "${OUT_DIR}"
check_device
snapshot_initial_state
trap cleanup EXIT

echo "=== Running offline unit test gate ==="
run_gradle :app:testDebugUnitTest --rerun-tasks

echo "=== Building :app and :functional debug APKs ==="
run_gradle :app:assembleDebug :functional:assembleDebug

if [[ "${THEME_ARG}" == "both" ]]; then
  run_theme_pass "light"
  run_theme_pass "dark"
else
  run_theme_pass "${THEME_ARG}"
fi

echo
echo "All requested functional test passes succeeded."
