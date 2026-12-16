# Safe ADB deploy guard for Lookout Android (never kills an active or paused recording)
param(
    [Parameter(Mandatory = $true)][string]$ApkPath,
    [Parameter(Mandatory = $true)][string]$Serial,
    [switch]$WaitUntilIdle,
    [int]$PollSeconds = 10,
    [switch]$Force
)

$ErrorActionPreference = 'Stop'
$Pkg = 'com.partofcosmos.lookout'

function Get-LookoutSessionState([string]$DevSerial) {
    $svc = (adb -s $DevSerial shell dumpsys activity services $Pkg 2>&1) -join "`n"
    $hasFgs = ($svc -match 'LookoutCaptureService') -and ($svc -match 'isForeground=true')
    $notif = (adb -s $DevSerial shell dumpsys notification --noredact 2>&1 |
        Select-String -Pattern 'com\.partofcosmos\.lookout|Lookout.*(Live|Paused)|lookout_capture_channel' -Context 0,2) -join "`n"
    $hasCaptureNotif = $notif -match 'Lookout.*(Live|Paused)'

    [PSCustomObject]@{
        Busy   = ($hasFgs -or $hasCaptureNotif)
        Detail = if ($notif -match '(Lookout.*(?:Live|Paused))') { $Matches[1] }
                 elseif ($hasFgs) { 'LookoutCaptureService foreground active' }
                 else { 'Idle' }
    }
}

if (-not (Test-Path $ApkPath)) { throw "APK not found: $ApkPath" }

while ($true) {
    $st = Get-LookoutSessionState -DevSerial $Serial
    if (-not $st.Busy) {
        Write-Host "[SAFE-DEPLOY] $Serial is IDLE. Installing $ApkPath..." -ForegroundColor Green
        adb -s $Serial install --user 0 -r $ApkPath
        exit $LASTEXITCODE
    }

    if ($Force) {
        Write-Warning "[SAFE-DEPLOY] -Force specified while $Serial is BUSY ($($st.Detail)). Proceeding..."
        adb -s $Serial install --user 0 -r $ApkPath
        exit $LASTEXITCODE
    }

    if (-not $WaitUntilIdle) {
        Write-Error "[BLOCKED] Refusing to deploy to ${Serial}: Lookout recording is active/paused ($($st.Detail)). Re-run with -WaitUntilIdle to defer until stopped."
        exit 2
    }

    Write-Host "[DEFERRED] $(Get-Date -Format 'HH:mm:ss') $Serial busy ($($st.Detail)); polling again in ${PollSeconds}s..." -ForegroundColor Yellow
    Start-Sleep -Seconds $PollSeconds
}
