<#
.SYNOPSIS
    SmartHeritageKit - Qualcomm Device Cloud (QDC) Automated Deploy, Demo & Evidence Pull Runner.

.DESCRIPTION
    Builds (optional), installs, pushes QDC sample feeds, launches SmartHeritageKit in QDC Replay Mode
    with QvicTelemetryHud enabled, records screen + filtered logcat in parallel, pulls all artifacts
    (qdc_demo.mp4, qdc_report.json, qdc_logcat.txt) before QDC session auto-reset, and prints a
    structured verification summary (Hexagon NPU HTP status, Vision ms, Depth ms, Peak RAM MB).

.PARAMETER AdbPort
    Local ADB server port (default: 5037; use custom port when forwarding QDC ADB over SSH tunnel).

.PARAMETER FeedName
    Heritage feed name passed via Intent extra `feed_name` (default: "dien_kinh_thien").
    Built-in feeds: "dien_kinh_thien", "thap_rua", "bo_dong_ho_guom".

.PARAMETER RecordSeconds
    Screen recording duration in seconds (default: 60, valid range 5..180).

.PARAMETER SkipBuild
    Skip `.\gradlew.bat assembleDebug` when `app\build\outputs\apk\debug\app-debug.apk` already exists.
#>

[CmdletBinding()]
param(
    [Parameter()]
    [ValidateRange(1024, 65535)]
    [int]$AdbPort = 5037,

    [Parameter()]
    [ValidateNotNullOrEmpty()]
    [string]$FeedName = "dien_kinh_thien",

    [Parameter()]
    [ValidateRange(5, 180)]
    [int]$RecordSeconds = 60,

    [Parameter()]
    [switch]$SkipBuild
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

# ==============================================================================
# Helper Functions
# ==============================================================================
function Write-Step {
    param([string]$StepNum, [string]$Message)
    Write-Host ""
    Write-Host "=================================================================" -ForegroundColor DarkCyan
    Write-Host "[$StepNum] $Message" -ForegroundColor Cyan
    Write-Host "=================================================================" -ForegroundColor DarkCyan
}

function Write-Ok {
    param([string]$Message)
    Write-Host "  [OK] $Message" -ForegroundColor Green
}

function Write-WarnMsg {
    param([string]$Message)
    Write-Host "  [WARN] $Message" -ForegroundColor Yellow
}

function Write-FailAndExit {
    param([string]$Message, [int]$ExitCode = 1)
    Write-Host "  [ERROR] $Message" -ForegroundColor Red
    exit $ExitCode
}

function Invoke-Adb {
    param(
        [Parameter(Mandatory = $true)]
        [string[]]$Arguments,
        [switch]$AllowFailure
    )
    $fullArgs = @("-P", "$AdbPort") + $Arguments
    $prevErrorAction = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        # PowerShell 5.1 treats native stderr progress lines (adb push/pull/install) as terminating
        # NativeCommandError when $ErrorActionPreference = "Stop". Temporarily lower inside this
        # call and rely strictly on $LASTEXITCODE for real error detection.
        $output = @(& adb @fullArgs 2>&1 | ForEach-Object { "$_" })
        $code = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $prevErrorAction
    }
    if (-not $AllowFailure -and $code -ne 0) {
        $cmdPreview = "adb " + ($fullArgs -join " ")
        Write-FailAndExit "Command failed (exit $code): $cmdPreview`n$($output -join "`n")" $code
    }
    return [PSCustomObject]@{
        ExitCode = $code
        Output   = $output
    }
}

function Extract-RegexGroup {
    param(
        [string]$Content,
        [string]$Pattern,
        [string]$Label,
        [string]$FilePath
    )
    $m = [regex]::Match($Content, $Pattern)
    if (-not $m.Success) {
        Write-FailAndExit "Could not parse '$Label' from source file: $FilePath"
    }
    return $m.Groups[1].Value.Trim()
}

# ==============================================================================
# Step 0: Resolve Workspace & Parse Exact Constants Directly From Source Code
# ==============================================================================
$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$ProjectRoot = (Resolve-Path (Join-Path $ScriptDir "..\..")).Path

$AppGradlePath     = Join-Path $ProjectRoot "app\build.gradle.kts"
$MainActivityPath  = Join-Path $ProjectRoot "app\src\main\java\com\smartheritage\kit\MainActivity.kt"
$QdcSourcePath     = Join-Path $ProjectRoot "core\input_source\src\main\java\com\smartheritage\core\inputsource\QdcReplaySource.kt"
$ExporterPath      = Join-Path $ProjectRoot "core\orchestrator\src\main\java\com\smartheritage\core\orchestrator\telemetry\QdcTelemetryExporter.kt"

foreach ($reqFile in @($AppGradlePath, $MainActivityPath, $QdcSourcePath, $ExporterPath)) {
    if (-not (Test-Path $reqFile)) {
        Write-FailAndExit "Required project source file missing: $reqFile"
    }
}

$AppGradleText    = Get-Content -Raw -Encoding UTF8 $AppGradlePath
$MainActivityText = Get-Content -Raw -Encoding UTF8 $MainActivityPath
$QdcSourceText    = Get-Content -Raw -Encoding UTF8 $QdcSourcePath
$ExporterText     = Get-Content -Raw -Encoding UTF8 $ExporterPath

$BaseAppId     = Extract-RegexGroup $AppGradleText 'applicationId\s*=\s*"([^"]+)"' "applicationId" $AppGradlePath
$Namespace     = Extract-RegexGroup $AppGradleText 'namespace\s*=\s*"([^"]+)"' "namespace" $AppGradlePath
$DebugSuffixMatch = [regex]::Match($AppGradleText, 'debug\s*\{[\s\S]*?applicationIdSuffix\s*=\s*"([^"]+)"')
$DebugSuffix   = if ($DebugSuffixMatch.Success) { $DebugSuffixMatch.Groups[1].Value.Trim() } else { "" }
$DebugPackage  = "$BaseAppId$DebugSuffix"
$ActivityComponent = "$DebugPackage/$Namespace.MainActivity"

$ExtraQdcMode  = Extract-RegexGroup $MainActivityText 'const\s+val\s+EXTRA_QDC_MODE\s*=\s*"([^"]+)"' "EXTRA_QDC_MODE" $MainActivityPath
$ExtraShowHud  = Extract-RegexGroup $MainActivityText 'const\s+val\s+EXTRA_SHOW_HUD\s*=\s*"([^"]+)"' "EXTRA_SHOW_HUD" $MainActivityPath
$ExtraFeedName = Extract-RegexGroup $MainActivityText 'const\s+val\s+EXTRA_FEED_NAME\s*=\s*"([^"]+)"' "EXTRA_FEED_NAME" $MainActivityPath

$FeedsDirName   = Extract-RegexGroup $QdcSourceText 'const\s+val\s+QDC_FEEDS_DIR_NAME\s*=\s*"([^"]+)"' "QDC_FEEDS_DIR_NAME" $QdcSourcePath
$ReportFileName = Extract-RegexGroup $ExporterText 'const\s+val\s+REPORT_FILE_NAME\s*=\s*"([^"]+)"' "REPORT_FILE_NAME" $ExporterPath
$ExporterLogTag = Extract-RegexGroup $ExporterText 'const\s+val\s+LOG_TAG\s*=\s*"([^"]+)"' "LOG_TAG" $ExporterPath

$DeviceExternalFilesDir = "/sdcard/Android/data/$DebugPackage/files"
$DeviceFeedsDir         = "$DeviceExternalFilesDir/$FeedsDirName"
$DeviceReportPath       = "$DeviceExternalFilesDir/$ReportFileName"
$DeviceVideoPath        = "/sdcard/qdc_demo.mp4"

$ApkPath        = Join-Path $ProjectRoot "app\build\outputs\apk\debug\app-debug.apk"
$LocalSamplesDir = Join-Path $ProjectRoot "app\src\main\assets\qdc_samples"
$Timestamp      = Get-Date -Format "yyyyMMdd_HHmmss"
$EvidenceDir    = Join-Path $ProjectRoot "outputs\qdc_evidence_$Timestamp"

Write-Host "SmartHeritageKit QDC Runner — Parsed Exact Config From Source:" -ForegroundColor White
Write-Host "  Workspace       : $ProjectRoot"
Write-Host "  Debug Package   : $DebugPackage"
Write-Host "  Launch Activity : $ActivityComponent"
Write-Host "  Intent Extras   : --ez $ExtraQdcMode true --ez $ExtraShowHud true --es $ExtraFeedName `"$FeedName`""
Write-Host "  Device Feed Dir : $DeviceFeedsDir"
Write-Host "  Device Report   : $DeviceReportPath"
Write-Host "  Exporter Tag    : $ExporterLogTag"
Write-Host "  ADB Port / Rec  : Port $AdbPort | ${RecordSeconds}s"

# ==============================================================================
# Bước 1: Build Debug APK (unless -SkipBuild)
# ==============================================================================
Write-Step "Bước 1/6" "Build & Verify app-debug.apk"

if (-not $SkipBuild) {
    $GradlewBat = Join-Path $ProjectRoot "gradlew.bat"
    if (-not (Test-Path $GradlewBat)) {
        Write-FailAndExit "gradlew.bat not found at $GradlewBat"
    }
    Write-Host "  Running .\gradlew.bat assembleDebug ..."
    Push-Location $ProjectRoot
    try {
        & $GradlewBat assembleDebug
        if ($LASTEXITCODE -ne 0) {
            Write-FailAndExit "Gradle build failed with exit code $LASTEXITCODE" $LASTEXITCODE
        }
    } finally {
        Pop-Location
    }
} else {
    Write-Ok "SkipBuild enabled — reusing existing APK."
}

if (-not (Test-Path $ApkPath)) {
    Write-FailAndExit "Debug APK not found at: $ApkPath`nRun without -SkipBuild to compile it."
}
$ApkSizeMb = [math]::Round((Get-Item $ApkPath).Length / 1MB, 2)
Write-Ok "Verified APK: $ApkPath ($ApkSizeMb MB)"

# ==============================================================================
# Bước 2: Check ADB Device over QDC SSH Tunnel & Query Snapdragon Hardware Info
# ==============================================================================
Write-Step "Bước 2/6" "Verify ADB Connection (Port $AdbPort) & Inspect Snapdragon Hardware"

if (-not (Get-Command adb -ErrorAction SilentlyContinue)) {
    Write-FailAndExit "adb.exe is not in PATH. Add Android SDK platform-tools to PATH first."
}

$devicesRes = Invoke-Adb -Arguments @("devices")
$onlineDevices = @($devicesRes.Output | Where-Object { $_ -match "^\S+\s+device(\s|$)" })

if ($onlineDevices.Count -eq 0) {
    Write-Host ""
    Write-Host "  No online Android device detected on ADB port $AdbPort!" -ForegroundColor Red
    Write-Host "  Raw output of 'adb -P $AdbPort devices':" -ForegroundColor Yellow
    $devicesRes.Output | ForEach-Object { Write-Host "    $_" -ForegroundColor Gray }
    Write-Host ""
    Write-Host "  [Hướng dẫn mở SSH Tunnel cho Qualcomm Device Cloud (QDC)]" -ForegroundColor Yellow
    Write-Host "   1. Đăng nhập QDC -> chọn thiết bị Snapdragon 8 Gen 3 / 8 Elite đang Active." -ForegroundColor White
    Write-Host "   2. Mở tab 'ADB / SSH Connect' trên giao diện QDC và chạy lệnh SSH tunnel:" -ForegroundColor White
    Write-Host "      ssh -N -L ${AdbPort}:localhost:5037 <qdc_user>@<qdc_host> -i <path_to_qdc_key.pem>" -ForegroundColor Green
    Write-Host "      (Hoặc mở QDC Desktop Client / Device Bridge nếu QDC cấp cổng forward riêng.)" -ForegroundColor White
    Write-Host "   3. Kiểm tra lại bằng: adb -P $AdbPort devices  (phải hiện trạng thái 'device')" -ForegroundColor White
    Write-Host "   4. Chạy lại script: .\tools\qdc_runner\deploy_and_run_qdc.ps1 -AdbPort $AdbPort -SkipBuild" -ForegroundColor Green
    exit 2
}

Write-Ok "Connected QDC device(s): $($onlineDevices -join ', ')"

$socModel      = ((Invoke-Adb -Arguments @("shell", "getprop", "ro.soc.model")).Output -join "").Trim()
$boardPlatform = ((Invoke-Adb -Arguments @("shell", "getprop", "ro.board.platform")).Output -join "").Trim()
$productModel  = ((Invoke-Adb -Arguments @("shell", "getprop", "ro.product.model")).Output -join "").Trim()
$androidVer    = ((Invoke-Adb -Arguments @("shell", "getprop", "ro.build.version.release")).Output -join "").Trim()

Write-Host ""
Write-Host "  Real Snapdragon Hardware Properties:" -ForegroundColor Green
Write-Host "    ro.soc.model             : $socModel"
Write-Host "    ro.board.platform        : $boardPlatform"
Write-Host "    ro.product.model         : $productModel"
Write-Host "    ro.build.version.release : Android $androidVer"

# Prepare evidence folder early so device info & logcat write cleanly into it
New-Item -ItemType Directory -Force -Path $EvidenceDir | Out-Null
@(
    "QDC Device Hardware Snapshot ($Timestamp)"
    "ro.soc.model=$socModel"
    "ro.board.platform=$boardPlatform"
    "ro.product.model=$productModel"
    "ro.build.version.release=$androidVer"
    "package=$DebugPackage"
    "feed_name=$FeedName"
    "record_seconds=$RecordSeconds"
) | Set-Content -Encoding UTF8 (Join-Path $EvidenceDir "device_info.txt")

# ==============================================================================
# Bước 3: Install APK & Push QDC Sample Feeds
# ==============================================================================
Write-Step "Bước 3/6" "Install Debug APK & Push QDC Sample Feeds"

Write-Host "  Installing APK with auto-granted runtime permissions (-r -g)..."
$installRes = Invoke-Adb -Arguments @("install", "-r", "-g", $ApkPath)
Write-Ok ($installRes.Output -join " | ")

Write-Host "  Creating feed directory on device: $DeviceFeedsDir"
Invoke-Adb -Arguments @("shell", "mkdir", "-p", $DeviceFeedsDir) | Out-Null

if (-not (Test-Path $LocalSamplesDir)) {
    Write-FailAndExit "Local QDC samples directory not found: $LocalSamplesDir"
}
$sampleFiles = @(Get-ChildItem -File $LocalSamplesDir)
if ($sampleFiles.Count -eq 0) {
    Write-WarnMsg "No files found inside $LocalSamplesDir; app will use internal asset fallback."
} else {
    foreach ($sf in $sampleFiles) {
        Invoke-Adb -Arguments @("push", $sf.FullName, "$DeviceFeedsDir/$($sf.Name)") | Out-Null
        Write-Ok "Pushed $($sf.Name) -> $DeviceFeedsDir/$($sf.Name)"
    }
}

# ==============================================================================
# Bước 4: Clear Old Logs & Launch App in QDC Replay Mode + Telemetry HUD
# ==============================================================================
Write-Step "Bước 4/6" "Clear Logcat & Launch SmartHeritageKit in QDC Mode"

Invoke-Adb -Arguments @("logcat", "-c") | Out-Null
Invoke-Adb -Arguments @("shell", "rm", "-f", $DeviceVideoPath, $DeviceReportPath) -AllowFailure | Out-Null
Write-Ok "Cleared old logcat buffer and stale QDC artifacts."

$amArgs = @(
    "shell", "am", "start",
    "-W", "-S",
    "-n", $ActivityComponent,
    "--ez", $ExtraQdcMode, "true",
    "--ez", $ExtraShowHud, "true",
    "--es", $ExtraFeedName, $FeedName
)
Write-Host "  Launching: adb -P $AdbPort $($amArgs -join ' ')"
$launchRes = Invoke-Adb -Arguments $amArgs
Write-Ok "App launched successfully."
$launchRes.Output | ForEach-Object { Write-Host "    $_" -ForegroundColor DarkGray }

# Brief warm-up settle so initial Activity surface is rendered before screenrecord begins
Start-Sleep -Seconds 2

# ==============================================================================
# Bước 5: Parallel ScreenRecord + Filtered Logcat Capture
# ==============================================================================
Write-Step "Bước 5/6" "Record QDC Demo Video (${RecordSeconds}s) & Capture Filtered Logcat in Parallel"

$LocalLogcatPath = Join-Path $EvidenceDir "qdc_logcat.txt"
$LocalLogcatErr  = Join-Path $EvidenceDir "qdc_logcat_err.txt"
$AdbExe = (Get-Command adb).Source

$logcatFilterArgs = @(
    "-P", "$AdbPort",
    "logcat", "-v", "time", "-s",
    "${ExporterLogTag}:I",
    "QdcTelemetryExporter:V",
    "OnnxQnnSessionManager:V",
    "VisionLandmarkRecognizer:V",
    "DepthEstimator:V",
    "QNN:V",
    "AndroidRuntime:E"
)
$recordArgs = @(
    "-P", "$AdbPort",
    "shell", "screenrecord",
    "--time-limit", "$RecordSeconds",
    $DeviceVideoPath
)

$logcatProc = $null
$recordProc = $null

try {
    Write-Host "  Starting filtered logcat -> $LocalLogcatPath"
    $logcatProc = Start-Process `
        -FilePath $AdbExe `
        -ArgumentList $logcatFilterArgs `
        -NoNewWindow `
        -PassThru `
        -RedirectStandardOutput $LocalLogcatPath `
        -RedirectStandardError $LocalLogcatErr

    Write-Host "  Starting screenrecord (${RecordSeconds}s) -> $DeviceVideoPath"
    Write-Host "  [TIP] Trong lúc đang quay trên QDC, bạn có thể vuốt xoay mô hình 3D, kéo TimelineSlider, kéo Simulate Temp và mở Radar Ăn-Chơi!" -ForegroundColor Yellow

    $recordProc = Start-Process `
        -FilePath $AdbExe `
        -ArgumentList $recordArgs `
        -NoNewWindow `
        -PassThru

    $timeoutMs = ($RecordSeconds + 20) * 1000
    $finished = $recordProc.WaitForExit($timeoutMs)
    if (-not $finished) {
        Write-WarnMsg "screenrecord exceeded timeout; stopping gracefully..."
        Invoke-Adb -Arguments @("shell", "pkill", "-2", "screenrecord") -AllowFailure | Out-Null
        $recordProc.WaitForExit(5000) | Out-Null
    }
    # Allow MP4 moov atom & last 1 Hz qdc_report.json sample to flush completely
    Start-Sleep -Seconds 2
    Write-Ok "Screen recording finished (${RecordSeconds}s)."
} finally {
    if ($null -ne $logcatProc -and -not $logcatProc.HasExited) {
        try {
            $logcatProc.Kill()
            $logcatProc.WaitForExit(3000) | Out-Null
        } catch {
            # Ignore already exited
        }
    }
    if ((Test-Path $LocalLogcatErr) -and ((Get-Item $LocalLogcatErr).Length -eq 0)) {
        Remove-Item $LocalLogcatErr -Force -ErrorAction SilentlyContinue
    }
}

$logLines = if (Test-Path $LocalLogcatPath) { @(Get-Content $LocalLogcatPath).Count } else { 0 }
Write-Ok "Captured filtered logcat: $LocalLogcatPath ($logLines lines)"

# ==============================================================================
# Bước 6: Pull Evidence (qdc_demo.mp4 + qdc_report.json) & Print Telemetry Summary
# ==============================================================================
Write-Step "Bước 6/6" "Pull QDC Evidence & Analyze Telemetry Report"

$LocalVideoPath  = Join-Path $EvidenceDir "qdc_demo.mp4"
$LocalReportPath = Join-Path $EvidenceDir $ReportFileName

$pullVideoRes = Invoke-Adb -Arguments @("pull", $DeviceVideoPath, $LocalVideoPath) -AllowFailure
if ($pullVideoRes.ExitCode -eq 0 -and (Test-Path $LocalVideoPath)) {
    $vidMb = [math]::Round((Get-Item $LocalVideoPath).Length / 1MB, 2)
    Write-Ok "Pulled video  -> $LocalVideoPath ($vidMb MB)"
} else {
    Write-WarnMsg "Could not pull $DeviceVideoPath ($($pullVideoRes.Output -join ' '))"
}

$pullReportRes = Invoke-Adb -Arguments @("pull", $DeviceReportPath, $LocalReportPath) -AllowFailure
if ($pullReportRes.ExitCode -ne 0 -or -not (Test-Path $LocalReportPath)) {
    Write-FailAndExit "Could not pull $DeviceReportPath from device.`nCheck $LocalLogcatPath for errors."
}
Write-Ok "Pulled report -> $LocalReportPath"

# Parse qdc_report.json and print concise executive verification table
$reportJson = Get-Content -Raw -Encoding UTF8 $LocalReportPath | ConvertFrom-Json
$samples = if (
    $null -ne $reportJson -and
    ($reportJson.PSObject.Properties.Name -contains "samples") -and
    $null -ne $reportJson.samples
) {
    @($reportJson.samples)
} else {
    @()
}

if ($samples.Count -eq 0) {
    Write-WarnMsg "qdc_report.json contains 0 telemetry samples!"
    exit 0
}

$backendsObserved = @($samples | ForEach-Object { $_.backend } | Where-Object { $_ } | Select-Object -Unique)
$npuDetected = @($backendsObserved | Where-Object { $_ -like "*Hexagon NPU (HTP)*" -or $_ -like "*HTP*" }).Count -gt 0
$npuSampleCount = @($samples | Where-Object { $_.backend -like "*Hexagon NPU (HTP)*" -or $_.backend -like "*HTP*" }).Count
$cpuFallbackCount = @($samples | Where-Object { $_.backend -like "*CPU Fallback*" }).Count

$visionSamples = @($samples | Where-Object { [double]$_.vision_ms -gt 0.0 } | ForEach-Object { [double]$_.vision_ms })
$depthSamples  = @($samples | Where-Object { [double]$_.depth_ms -gt 0.0 } | ForEach-Object { [double]$_.depth_ms })
$geoSamples    = @($samples | Where-Object { [double]$_.georag_ms -gt 0.0 } | ForEach-Object { [double]$_.georag_ms })
$ramSamples    = @($samples | ForEach-Object { [int]$_.ram_mb })
$nativeSamples = @($samples | Where-Object { ($_.PSObject.Properties.Name -contains "native_heap_mb") -and $null -ne $_.native_heap_mb } | ForEach-Object { [int]$_.native_heap_mb })
$jvmSamples    = @($samples | Where-Object { ($_.PSObject.Properties.Name -contains "jvm_heap_mb") -and $null -ne $_.jvm_heap_mb } | ForEach-Object { [int]$_.jvm_heap_mb })
$statesSeen    = @($samples | ForEach-Object { $_.state } | Where-Object { $_ } | Select-Object -Unique)
$thermalsSeen  = @($samples | ForEach-Object { $_.thermal_tier } | Where-Object { $_ } | Select-Object -Unique)

$visionAvg = if ($visionSamples.Count -gt 0) { [math]::Round(($visionSamples | Measure-Object -Average).Average, 2) } else { 0.0 }
$visionMax = if ($visionSamples.Count -gt 0) { [math]::Round(($visionSamples | Measure-Object -Maximum).Maximum, 2) } else { 0.0 }
$depthAvg  = if ($depthSamples.Count -gt 0)  { [math]::Round(($depthSamples  | Measure-Object -Average).Average, 2) } else { 0.0 }
$depthMax  = if ($depthSamples.Count -gt 0)  { [math]::Round(($depthSamples  | Measure-Object -Maximum).Maximum, 2) } else { 0.0 }
$geoAvg    = if ($geoSamples.Count -gt 0)    { [math]::Round(($geoSamples    | Measure-Object -Average).Average, 2) } else { 0.0 }
$peakRamMb = if ($ramSamples.Count -gt 0)    { ($ramSamples | Measure-Object -Maximum).Maximum } else { 0 }
$peakNativeMb = if ($nativeSamples.Count -gt 0) { ($nativeSamples | Measure-Object -Maximum).Maximum } else { 0 }
$peakJvmMb    = if ($jvmSamples.Count -gt 0)    { ($jvmSamples | Measure-Object -Maximum).Maximum } else { 0 }
$ramWarnHit = @($samples | Where-Object { ($_.PSObject.Properties.Name -contains "ram_warning_over_2500mb") -and $_.ram_warning_over_2500mb -eq $true }).Count -gt 0

$npuStatusLabel = if ($npuDetected -and $cpuFallbackCount -gt 0) {
    "YES (Partial) — Hexagon NPU (HTP): $npuSampleCount/$($samples.Count) samples; CPU Fallback: $cpuFallbackCount/$($samples.Count) samples"
} elseif ($npuDetected) {
    "YES — Hexagon NPU (HTP) Active ($npuSampleCount/$($samples.Count) samples)"
} else {
    "NO — CPU Fallback / Standby only"
}

$reportFeedName = if ($reportJson.PSObject.Properties.Name -contains "feed_name") { $reportJson.feed_name } else { $FeedName }

$summaryRows = @(
    [PSCustomObject]@{ Metric = "Device (SoC / Model)"; Value = "$socModel / $productModel (Android $androidVer)" }
    [PSCustomObject]@{ Metric = "Feed / Samples";       Value = "$reportFeedName ($($samples.Count) samples @ 1 Hz)" }
    [PSCustomObject]@{ Metric = "Hexagon NPU (HTP)";    Value = $npuStatusLabel }
    [PSCustomObject]@{ Metric = "Observed Backends";    Value = ($backendsObserved -join ", ") }
    [PSCustomObject]@{ Metric = "Vision Latency (ms)";  Value = "Avg: $visionAvg ms | Max: $visionMax ms" }
    [PSCustomObject]@{ Metric = "Depth Latency (ms)";   Value = "Avg: $depthAvg ms | Max: $depthMax ms" }
    [PSCustomObject]@{ Metric = "Geo-RAG Latency (ms)"; Value = "Avg: $geoAvg ms (Target < 15 ms)" }
    [PSCustomObject]@{ Metric = "Peak RAM (MB)";        Value = "$peakRamMb MB (Native Peak: $peakNativeMb MB | JVM Peak: $peakJvmMb MB | Warn>2.5GB: $ramWarnHit)" }
    [PSCustomObject]@{ Metric = "States Traversed";     Value = ($statesSeen -join " -> ") }
    [PSCustomObject]@{ Metric = "Thermal Tiers Seen";   Value = ($thermalsSeen -join ", ") }
)

Write-Host ""
Write-Host "================ QDC TELEMETRY VERIFICATION SUMMARY ================" -ForegroundColor Green
$summaryRows | Format-Table -AutoSize -Wrap
Write-Host "====================================================================" -ForegroundColor Green

# Persist summary markdown alongside evidence artifacts for direct QVIC attachment
$summaryMdPath = Join-Path $EvidenceDir "qdc_summary.md"
$mdLines = @(
    "# SmartHeritageKit — Qualcomm Device Cloud (QDC) Verification Summary",
    "",
    "- **Captured At**: ``$Timestamp``",
    "- **Evidence Folder**: ``$EvidenceDir``",
    "",
    "| Metric | Value |",
    "| :--- | :--- |"
)
foreach ($row in $summaryRows) {
    $mdLines += "| $($row.Metric) | $($row.Value) |"
}
$mdLines | Set-Content -Encoding UTF8 $summaryMdPath

Write-Ok "All QDC evidence saved safely to: $EvidenceDir"
Write-Host "  - qdc_demo.mp4"
Write-Host "  - $ReportFileName"
Write-Host "  - qdc_logcat.txt"
Write-Host "  - device_info.txt"
Write-Host "  - qdc_summary.md"

