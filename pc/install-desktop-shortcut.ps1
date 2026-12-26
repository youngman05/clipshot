param(
    [switch]$AutoStart
)

$ErrorActionPreference = "Stop"

$PcDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$RepoRoot = Split-Path -Parent $PcDir
$ServerScript = Join-Path $PcDir "clipshot_server.py"
$IconPath = Join-Path $PcDir "clipshot.ico"

if (-not (Test-Path $ServerScript)) {
    throw "Cannot find server script: $ServerScript"
}

$PythonW = (Get-Command pythonw -ErrorAction SilentlyContinue).Source
if (-not $PythonW) {
    $Python = (Get-Command python -ErrorAction SilentlyContinue).Source
    if (-not $Python) {
        throw "Python not found in PATH. Please install Python 3.10+ first."
    }
    $PythonW = $Python
}

function New-ClipShotShortcut {
    param(
        [string]$ShortcutPath,
        [string]$Arguments
    )
    $Shell = New-Object -ComObject WScript.Shell
    $Shortcut = $Shell.CreateShortcut($ShortcutPath)
    $Shortcut.TargetPath = $PythonW
    $Shortcut.Arguments = $Arguments
    $Shortcut.WorkingDirectory = $RepoRoot
    $Shortcut.Description = "ClipShot - Bluetooth screenshot sync to tablet"
    if (Test-Path $IconPath) {
        $Shortcut.IconLocation = "$IconPath,0"
    }
    $Shortcut.Save()
    Write-Host "Created shortcut: $ShortcutPath"
}

$Desktop = [Environment]::GetFolderPath("Desktop")
$DesktopShortcut = Join-Path $Desktop "ClipShot.lnk"
New-ClipShotShortcut -ShortcutPath $DesktopShortcut -Arguments "`"$ServerScript`""

if ($AutoStart) {
    $Startup = [Environment]::GetFolderPath("Startup")
    $StartupShortcut = Join-Path $Startup "ClipShot.lnk"
    New-ClipShotShortcut -ShortcutPath $StartupShortcut -Arguments "`"$ServerScript`""
}
