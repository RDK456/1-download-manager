<#
.SYNOPSIS
    Fails when the built Windows app keeps the processor busy while doing nothing.

.DESCRIPTION
    Starts the app from the build folder, on a throwaway profile, first to the tray and
    then with its window open, and measures its CPU time over ten seconds each. A copy
    of the app already running is left alone: the profile has its own instance lock.

    Needs :desktop:createDistributable and :desktop:prepareDistributable first.

.EXAMPLE
    .\scripts\check-idle-cpu.ps1
#>
param(
    # CPU seconds allowed in each ten-second window. A healthy build uses about 0.1;
    # the faults this catches used 4 to 9.
    [double]$Limit = 1.0
)
$ErrorActionPreference = 'Stop'

$root = Join-Path (Split-Path -Parent $PSScriptRoot) 'desktop\build\compose\binaries\main\app\Open Download Manager'
$app = Join-Path $root 'app'
$java = Join-Path $root 'runtime\bin\java.exe'
if (-not (Test-Path $java)) { throw "No built app at $root. Run :desktop:createDistributable :desktop:prepareDistributable first." }

$profileDir = Join-Path ([IO.Path]::GetTempPath()) "dlm-idle-cpu-$PID"
$data = Join-Path $profileDir 'AppData\Roaming\1DownloadManager'
New-Item -ItemType Directory -Force $data | Out-Null
[IO.File]::WriteAllText("$data\settings.json", '{"setupComplete":true,"browserCaptureEnabled":false}')

# The packaged launcher's own classpath and options, run by plain java.exe: the .exe
# would use the real profile.
$cfg = Get-Content (Join-Path $app 'Open Download Manager.cfg')
$classpath = ($cfg | Where-Object { $_ -like 'app.classpath=*' } | ForEach-Object { $_.Substring(14).Replace('$APPDIR', $app) }) -join ';'
$options = @($cfg | Where-Object { $_ -like 'java-options=*' } | ForEach-Object { $_.Substring(13).Replace('$APPDIR', $app) })
$launch = @("-Duser.home=$profileDir") + $options + @('-cp', $classpath, 'com.downloadhub.desktop.MainKt')
function Join-Arguments($list) { ($list | ForEach-Object { '"' + $_ + '"' }) -join ' ' }

function Measure-Idle([Diagnostics.Process]$process, [string]$label) {
    $process.Refresh()
    if ($process.HasExited) { throw "The app exited during the idle check ($label)." }
    $before = $process.TotalProcessorTime.TotalSeconds
    Start-Sleep -Seconds 10
    $process.Refresh()
    $used = $process.TotalProcessorTime.TotalSeconds - $before
    Write-Host ("Idle CPU, {0}: {1:N2} s in 10 s (limit {2:N2})" -f $label, $used, $Limit)
    if ($used -gt $Limit) { throw ("The app is not idle ({0}): {1:N2} CPU seconds in 10." -f $label, $used) }
}

$main = $null
try {
    $main = Start-Process $java -ArgumentList (Join-Arguments ($launch + '--minimized')) -PassThru -WindowStyle Hidden `
        -WorkingDirectory $profileDir -RedirectStandardError (Join-Path $profileDir 'err.log')
    Start-Sleep -Seconds 20
    Measure-Idle $main 'in the tray'
    # A second copy asks the first to show its window, then leaves.
    Start-Process $java -ArgumentList (Join-Arguments $launch) -WindowStyle Hidden -WorkingDirectory $profileDir
    Start-Sleep -Seconds 25
    $main.Refresh()
    if (-not $main.MainWindowTitle) { throw 'The window did not open, so its idle CPU was not measured.' }
    Measure-Idle $main 'window open'
} finally {
    if ($main -and -not $main.HasExited) { Stop-Process -Id $main.Id -Force -Confirm:$false; $main.WaitForExit(5000) | Out-Null }
    Remove-Item $profileDir -Recurse -Force -ErrorAction SilentlyContinue
}
