#!/usr/bin/env bash
set -euo pipefail

# This customised build is installed from your own local build, never from the official releases
# (those lack the custom features and are signed with a different key).
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
DEFAULT_LOCAL_APK="${SCRIPT_DIR}/app/build/outputs/apk/release/app-release.apk"
SERVICE_COMPONENT="com.glassdock.launcher/com.glassdock.launcher.HomeRedirectService"
UPDATE_ONLY=false
LOCAL_APK=""

while [[ $# -gt 0 ]]; do
  case "$1" in
    --update|--update-only)
      UPDATE_ONLY=true
      shift
      ;;
    --apk)
      if [[ $# -lt 2 ]]; then
        echo "Error: --apk requires a path argument." >&2
        exit 1
      fi
      LOCAL_APK="$2"
      shift 2
      ;;
    -h|--help)
      echo "Usage: $0 [--update|--update-only] [--apk /path/to/app-release.apk]"
      exit 0
      ;;
    *)
      echo "Error: Unknown option '$1'. Use --help for usage." >&2
      exit 1
      ;;
  esac
done

# 1. Verify ADB connection
if ! command -v adb >/dev/null 2>&1; then
  echo "Error: adb is not installed or not in PATH." >&2
  exit 1
fi

ADB_STATE="$(adb get-state 2>/dev/null | tr -d '\r\n' || true)"
if [[ "$ADB_STATE" != "device" ]]; then
  echo "Error: No active ADB device found. Run 'adb connect <TV_IP>:5555' first." >&2
  exit 1
fi

SERIAL="$(adb get-serialno 2>/dev/null | tr -d '\r\n' || true)"
MANUFACTURER="$(adb shell getprop ro.product.manufacturer 2>/dev/null | tr -d '\r\n' || true)"
MANUFACTURER_LOWER="$(printf '%s' "$MANUFACTURER" | tr '[:upper:]' '[:lower:]')"
IS_FIRE_TV=false
if [[ "$MANUFACTURER_LOWER" == "amazon" ]] || adb shell pm path com.amazon.tv.settings.v2 >/dev/null 2>&1; then
  IS_FIRE_TV=true
fi

echo "==> Connected to ${SERIAL} (Fire TV: ${IS_FIRE_TV})"

# 2. Locate the Glass Dock APK (given path, or this repo's release build output)
# Install kit layout (APK next to this script) first, then the repo's build output.
if [[ -z "$LOCAL_APK" && -f "${SCRIPT_DIR}/app-release.apk" ]]; then
  LOCAL_APK="${SCRIPT_DIR}/app-release.apk"
fi
APK_TO_INSTALL="${LOCAL_APK:-$DEFAULT_LOCAL_APK}"
if [[ ! -f "$APK_TO_INSTALL" ]]; then
  echo "Error: APK file not found at '$APK_TO_INSTALL'. Build it first with: ./gradlew assembleRelease" >&2
  exit 1
fi
echo "==> Using local APK: $APK_TO_INSTALL"

if [[ "$UPDATE_ONLY" == false ]]; then
  # 3. Speed up UI animations
  echo "==> Speeding up UI animations (0.5x)..."
  adb shell settings put global window_animation_scale 0.5 || true
  adb shell settings put global transition_animation_scale 0.5 || true
  adb shell settings put global animator_duration_scale 0.5 || true

  if [[ "$IS_FIRE_TV" == true ]]; then
    # 4. Restrict background activity (Fire TV)
    # Streaming apps you use daily keep background running so they open quickly and
    # keep their sessions; "allow" also undoes a restriction from an earlier run.
    echo "==> Keeping Netflix, Disney+ and YouTube free to run in the background..."
    KEEP_BACKGROUND_PACKAGES=(
      com.netflix.ninja
      com.disney.disneyplus
      com.amazon.firetv.youtube
    )
    for pkg in "${KEEP_BACKGROUND_PACKAGES[@]}"; do
      adb shell cmd appops set "$pkg" RUN_IN_BACKGROUND allow >/dev/null 2>&1 || true
    done

    echo "==> Restricting Fire TV background activity..."
    BG_PACKAGES=(
      com.amazon.firebat
      com.amazon.venezia
      com.amazon.ceviche
      com.amazon.prism.android.service
      com.amazon.whisperlink.core.android
      com.amazon.vizzini
      com.amazon.neo.minerva
      com.amazon.device.telemetry.emitter
    )

    for pkg in "${BG_PACKAGES[@]}"; do
      adb shell cmd appops set "$pkg" RUN_IN_BACKGROUND ignore >/dev/null 2>&1 || true
    done

    # 5. Disable OTA updates, telemetry, Alexa & bloatware (Fire TV)
    echo "==> Disabling Fire TV OTA updates, telemetry, and bloatware (ignoring missing/protected packages)..."
    DISABLE_PACKAGES=(
      # OTA updates
      com.amazon.device.software.ota
      com.amazon.device.software.ota.override
      com.amazon.settings.systemupdates
      # Telemetry, ads, ACR & diagnostics
      com.amazon.tv.acr
      com.amazon.ftvads.deeplinking
      com.amazon.hybridadidservice
      com.amazon.advertisingidsettings
      com.amazon.media.recommendations
      com.amazon.dp.logger
      com.amazon.perfcollection
      com.amazon.perfc
      com.amazon.wirelessmetrics.service
      com.amazon.device.crashmanager
      com.amazon.device.logmanager
      com.amazon.device.metrics
      com.amazon.tcomm
      com.amazon.client.metrics
      # Alexa voice & background services
      com.amazon.vizzini
      com.amazon.alexamediaplayer.runtime.ftv
      com.amazon.tv.alexanotifications
      com.amazon.tv.alexaalerts
      com.amazon.alexadirectivebrokerservice
      com.amazon.alexa.datastore.app
      # Built-in Amazon & pre-installed bloatware
      com.amazon.imdb.tv.android.app
      com.amazon.bueller.music
      com.amazon.bueller.photos
      com.amazon.ags.app
      com.amazon.amazonshop
      com.amazon.hedwig
      com.amazon.luna
      com.amazon.gamehub
      com.amazon.minitv.android.app
      com.amazon.shoptv.client
      com.amazon.shoptv.firetv.client
      com.amazon.cloud9
      com.amazon.tv.livetv
      com.amazon.smarthomemapviewapp
      com.amazon.spotify.mediabrowserservice
      com.amazon.sneakpeek
      com.amazon.tv.ftvambient
      com.amazon.tmm.tutorial
      com.amazon.storm.lightning.tutorial
      com.amazon.tv.releasenotes
    )

    for pkg in "${DISABLE_PACKAGES[@]}"; do
      adb shell pm disable-user --user 0 "$pkg" >/dev/null 2>&1 || true
    done
  fi

  # 6. Trim caches
  echo "==> Trimming app caches..."
  adb shell pm trim-caches 1G >/dev/null 2>&1 || true
fi

# 7. Install Glass Dock & grant permissions
echo "==> Installing Glass Dock..."
if ! adb install -r "$APK_TO_INSTALL"; then
  echo "==> In-place upgrade failed (likely migrating from an older debug-signed build). Reinstalling cleanly..."
  adb uninstall com.glassdock.launcher >/dev/null 2>&1 || true
  adb install "$APK_TO_INSTALL"
fi

echo "==> Configuring Glass Dock as default launcher & enabling in-app auto-updates..."
adb shell cmd package set-home-activity com.glassdock.launcher/.HomeActivity >/dev/null 2>&1 || true
adb shell appops set com.glassdock.launcher SYSTEM_ALERT_WINDOW allow >/dev/null 2>&1 || true
adb shell appops set com.glassdock.launcher REQUEST_INSTALL_PACKAGES allow >/dev/null 2>&1 || true
adb shell pm grant com.glassdock.launcher android.permission.READ_LOGS >/dev/null 2>&1 || true
adb shell dumpsys deviceidle whitelist +com.glassdock.launcher >/dev/null 2>&1 || true
adb shell am set-standby-bucket com.glassdock.launcher active >/dev/null 2>&1 || true

# Preserve any existing accessibility services when enabling HomeRedirectService
EXISTING_SERVICES="$(adb shell settings get secure enabled_accessibility_services 2>/dev/null | tr -d '\r\n' || true)"
if [[ -z "$EXISTING_SERVICES" || "$EXISTING_SERVICES" == "null" ]]; then
  NEW_SERVICES="$SERVICE_COMPONENT"
elif [[ ":$EXISTING_SERVICES:" == *":$SERVICE_COMPONENT:"* ]]; then
  NEW_SERVICES="$EXISTING_SERVICES"
else
  NEW_SERVICES="${EXISTING_SERVICES}:${SERVICE_COMPONENT}"
fi

adb shell settings put secure accessibility_enabled 1
adb shell settings put secure enabled_accessibility_services "$NEW_SERVICES"

if [[ "$UPDATE_ONLY" == true ]]; then
  echo "==> Done! Glass Dock has been updated (HomeRedirectService enabled)."
  exit 0
fi

# 8. Reboot. ADB debugging is left ON so the Glass Remote phone app can connect.
echo "==> Rebooting TV (ADB debugging stays on for the Glass Remote phone app)..."
adb shell reboot >/dev/null 2>&1 || true

echo "==> Done! Your TV is rebooting into Glass Dock."
