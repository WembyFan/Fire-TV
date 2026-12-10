param(
    [Alias("Update")]
    [switch]$UpdateOnly,
    [Alias("Apk")]
    [string]$ApkPath = ""
)

$ErrorActionPreference = "Stop"

# This customised build is installed from your own local build, never from the official releases
# (those lack the custom features and are signed with a different key).
$DefaultLocalApk = Join-Path $PSScriptRoot "app\build\outputs\apk\release\app-release.apk"
$ServiceComponent = "com.glassdock.launcher/com.glassdock.launcher.HomeRedirectService"
$TmpApk = Join-Path $env:TEMP ("glassdock-" + [guid]::NewGuid().ToString() + ".apk")

try {
    # 1. Verify ADB connection
    if (-not (Get-Command adb -ErrorAction SilentlyContinue)) {
        Write-Error "adb is not installed or not in PATH."
    }

    $state = (& adb get-state 2>$null)
    if ($null -ne $state) { $state = $state.Trim() }
    if ($LASTEXITCODE -ne 0 -or $state -ne "device") {
        Write-Error "No active ADB device found. Run 'adb connect <TV_IP>:5555' first."
    }

    $serial = (& adb get-serialno 2>$null)
    if ($null -ne $serial) { $serial = $serial.Trim() }
    $manufacturer = (& adb shell getprop ro.product.manufacturer 2>$null)
    if ($null -ne $manufacturer) { $manufacturer = $manufacturer.Trim() }
    $fireSettingsPath = & adb shell pm path com.amazon.tv.settings.v2 2>$null
    $isFireTv = ($manufacturer -ieq "Amazon") -or ($LASTEXITCODE -eq 0 -and -not [string]::IsNullOrWhiteSpace($fireSettingsPath))
    Write-Host "==> Connected to $serial (Fire TV: $isFireTv)"

    # 2. Locate the Glass Dock APK (given path, or this repo's release build output)
    if ([string]::IsNullOrWhiteSpace($ApkPath)) {
        # Install kit layout (APK next to this script) first, then the repo's build output.
        $KitApk = Join-Path $PSScriptRoot "app-release.apk"
        $ApkPath = if (Test-Path $KitApk) { $KitApk } else { $DefaultLocalApk }
    }
    if (-not (Test-Path $ApkPath)) {
        Write-Error "APK file not found at '$ApkPath'. Build it first with: .\gradlew.bat assembleRelease"
    }
    $ApkToInstall = (Resolve-Path $ApkPath).Path
    Write-Host "==> Using local APK: $ApkToInstall"

    if (-not $UpdateOnly) {
        # 3. Speed up UI animations
        Write-Host "==> Speeding up UI animations (0.5x)..."
        & adb shell settings put global window_animation_scale 0.5 2>$null
        & adb shell settings put global transition_animation_scale 0.5 2>$null
        & adb shell settings put global animator_duration_scale 0.5 2>$null

        if ($isFireTv) {
            # 4. Restrict background activity (Fire TV)
            # Streaming apps you use daily keep background running so they open quickly and
            # keep their sessions; "allow" also undoes a restriction from an earlier run.
            Write-Host "==> Keeping Netflix, Disney+ and YouTube free to run in the background..."
            $KeepBackgroundPackages = @(
                "com.netflix.ninja",
                "com.disney.disneyplus",
                "com.amazon.firetv.youtube"
            )
            foreach ($pkg in $KeepBackgroundPackages) {
                & adb shell cmd appops set $pkg RUN_IN_BACKGROUND allow 2>$null | Out-Null
            }

            Write-Host "==> Restricting Fire TV background activity..."
            $BgPackages = @(
                "com.amazon.firebat",
                "com.amazon.venezia",
                "com.amazon.ceviche",
                "com.amazon.prism.android.service",
                "com.amazon.whisperlink.core.android",
                "com.amazon.vizzini",
                "com.amazon.neo.minerva",
                "com.amazon.device.telemetry.emitter"
            )

            foreach ($pkg in $BgPackages) {
                & adb shell cmd appops set $pkg RUN_IN_BACKGROUND ignore 2>$null | Out-Null
            }

            # 5. Disable OTA updates, telemetry, Alexa & bloatware (Fire TV)
            Write-Host "==> Disabling Fire TV OTA updates, telemetry, and bloatware (ignoring missing/protected packages)..."
            $DisablePackages = @(
                # OTA updates
                "com.amazon.device.software.ota",
                "com.amazon.device.software.ota.override",
                "com.amazon.settings.systemupdates",
                # Telemetry, ads, ACR & diagnostics
                "com.amazon.tv.acr",
                "com.amazon.ftvads.deeplinking",
                "com.amazon.hybridadidservice",
                "com.amazon.advertisingidsettings",
                "com.amazon.media.recommendations",
                "com.amazon.dp.logger",
                "com.amazon.perfcollection",
                "com.amazon.perfc",
                "com.amazon.wirelessmetrics.service",
                "com.amazon.device.crashmanager",
                "com.amazon.device.logmanager",
                "com.amazon.device.metrics",
                "com.amazon.tcomm",
                "com.amazon.client.metrics",
                # Alexa voice & background services
                "com.amazon.vizzini",
                "com.amazon.alexamediaplayer.runtime.ftv",
                "com.amazon.tv.alexanotifications",
                "com.amazon.tv.alexaalerts",
                "com.amazon.alexadirectivebrokerservice",
                "com.amazon.alexa.datastore.app",
                # Built-in Amazon & pre-installed bloatware
                "com.amazon.imdb.tv.android.app",
                "com.amazon.bueller.music",
                "com.amazon.bueller.photos",
                "com.amazon.ags.app",
                "com.amazon.amazonshop",
                "com.amazon.hedwig",
                "com.amazon.luna",
                "com.amazon.gamehub",
                "com.amazon.minitv.android.app",
                "com.amazon.shoptv.client",
                "com.amazon.shoptv.firetv.client",
                "com.amazon.cloud9",
                "com.amazon.tv.livetv",
                "com.amazon.smarthomemapviewapp",
                "com.amazon.spotify.mediabrowserservice",
                "com.amazon.sneakpeek",
                "com.amazon.tv.ftvambient",
                "com.amazon.tmm.tutorial",
                "com.amazon.storm.lightning.tutorial",
                "com.amazon.tv.releasenotes"
            )

            foreach ($pkg in $DisablePackages) {
                & adb shell pm disable-user --user 0 $pkg 2>$null | Out-Null
            }
        }

        # 6. Trim caches
        Write-Host "==> Trimming app caches..."
        & adb shell pm trim-caches 1G 2>$null | Out-Null
    }

    # 7. Install Glass Dock & grant permissions
    Write-Host "==> Installing Glass Dock..."
    & adb install -r $ApkToInstall
    if ($LASTEXITCODE -ne 0) {
        Write-Host "==> In-place upgrade failed (likely migrating from an older debug-signed build). Reinstalling cleanly..."
        & adb uninstall com.glassdock.launcher 2>$null | Out-Null
        & adb install $ApkToInstall
        if ($LASTEXITCODE -ne 0) {
            Write-Error "Failed to install Glass Dock APK."
        }
    }

    Write-Host "==> Configuring Glass Dock as default launcher & enabling in-app auto-updates..."
    & adb shell cmd package set-home-activity com.glassdock.launcher/.HomeActivity 2>$null | Out-Null
    & adb shell appops set com.glassdock.launcher SYSTEM_ALERT_WINDOW allow 2>$null | Out-Null
    & adb shell appops set com.glassdock.launcher REQUEST_INSTALL_PACKAGES allow 2>$null | Out-Null
    & adb shell pm grant com.glassdock.launcher android.permission.READ_LOGS 2>$null | Out-Null
    & adb shell dumpsys deviceidle whitelist +com.glassdock.launcher 2>$null | Out-Null
    & adb shell am set-standby-bucket com.glassdock.launcher active 2>$null | Out-Null

    # Preserve existing accessibility services when enabling HomeRedirectService
    $existingServices = (& adb shell settings get secure enabled_accessibility_services 2>$null)
    if ($null -ne $existingServices) { $existingServices = $existingServices.Trim() }
    if ([string]::IsNullOrWhiteSpace($existingServices) -or $existingServices -eq "null") {
        $newServices = $ServiceComponent
    } elseif (($existingServices -split ":") -contains $ServiceComponent) {
        $newServices = $existingServices
    } else {
        $newServices = "$existingServices`:$ServiceComponent"
    }

    & adb shell settings put secure accessibility_enabled 1
    & adb shell settings put secure enabled_accessibility_services $newServices

    if ($UpdateOnly) {
        Write-Host "==> Done! Glass Dock has been updated (HomeRedirectService enabled)."
        return
    }

    # 8. Reboot. ADB debugging is left ON so the Glass Remote phone app can connect.
    Write-Host "==> Rebooting TV (ADB debugging stays on for the Glass Remote phone app)..."
    & adb shell reboot 2>$null | Out-Null

    Write-Host "==> Done! Your TV is rebooting into Glass Dock."
}
finally {
    if (Test-Path $TmpApk) {
        Remove-Item $TmpApk -Force
    }
}
