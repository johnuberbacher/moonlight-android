# Closes the games that Steam is currently running, including non-Steam games added to its library.
# Meant as a Sunshine "Undo Command", which runs when a session is ended (not when a device just
# disconnects). watch-stream.ps1 also uses it.
#
# Games get a chance to close normally first, then are forced. Unsaved progress can be lost.
# Run with -WhatIf to see what it would close without closing anything.
[CmdletBinding(SupportsShouldProcess)]
param(
    [int]$GraceSeconds = 5,
    # Steam apps to leave running, by install folder name
    [string[]]$Exclude = @('wallpaper_engine', 'SteamVR')
)

$steamKey = 'HKCU:\Software\Valve\Steam'
$steam = Get-ItemProperty $steamKey -ErrorAction SilentlyContinue
if (-not $steam.SteamPath) { Write-Output 'Steam not found for this user'; exit 0 }

$appIds = @(Get-ChildItem "$steamKey\Apps" -ErrorAction SilentlyContinue |
    Where-Object { $_.GetValue('Running') -eq 1 } | ForEach-Object { $_.PSChildName })
if ($steam.RunningAppID) { $appIds += [string]$steam.RunningAppID }
$appIds = @($appIds | Sort-Object -Unique)

$libraries = @($steam.SteamPath)
$vdf = Join-Path $steam.SteamPath 'steamapps\libraryfolders.vdf'
if (Test-Path -LiteralPath $vdf) {
    $libraries += [regex]::Matches((Get-Content -LiteralPath $vdf -Raw), '"path"\s+"([^"]+)"') |
        ForEach-Object { $_.Groups[1].Value -replace '\\\\', '\' }
}

$folders = @(foreach ($library in $libraries) {
    foreach ($id in $appIds) {
        $manifest = Join-Path $library "steamapps\appmanifest_$id.acf"
        if ((Test-Path -LiteralPath $manifest) -and
            (Get-Content -LiteralPath $manifest -Raw) -match '"installdir"\s+"([^"]+)"' -and
            $Exclude -notcontains $Matches[1]) {
            [IO.Path]::GetFullPath((Join-Path $library "steamapps\common\$($Matches[1])")) + '\'
        }
    }
})
$folders = @($folders | Sort-Object -Unique)

# Non-Steam games have no install folder to go by. Instead, find the ones that Steam started itself,
# plus anything they started. The same program opened some other way is left alone.
function Get-ShortcutProcess {
    $exes = @(foreach ($file in Get-ChildItem (Join-Path $steam.SteamPath 'userdata\*\config\shortcuts.vdf') -ErrorAction SilentlyContinue) {
        $text = [Text.Encoding]::UTF8.GetString([IO.File]::ReadAllBytes($file.FullName))
        [regex]::Matches($text, '(?i)\x01exe\x00"?([^"\x00]+)') | ForEach-Object { $_.Groups[1].Value.Trim() -replace '/', '\' }
    })
    if (-not $exes) { return }

    $steamExe = [IO.Path]::GetFullPath((Join-Path $steam.SteamPath 'steam.exe'))
    $all = @(Get-CimInstance Win32_Process)
    $steamIds = @($all | Where-Object { $_.ExecutablePath -eq $steamExe } | ForEach-Object { $_.ProcessId })
    $queue = New-Object Collections.Queue
    $all | Where-Object { $steamIds -contains $_.ParentProcessId -and $_.ExecutablePath -and $exes -contains $_.ExecutablePath } |
        ForEach-Object { $queue.Enqueue($_) }
    while ($queue.Count) {
        $process = $queue.Dequeue()
        Get-Process -Id $process.ProcessId -ErrorAction SilentlyContinue
        # Process IDs get reused, so a real child can't be older than its parent
        $all | Where-Object { $_.ParentProcessId -eq $process.ProcessId -and $_.CreationDate -ge $process.CreationDate } |
            ForEach-Object { $queue.Enqueue($_) }
    }
}

function Get-FolderProcess {
    if (-not $folders) { return }
    Get-Process | Where-Object {
        $path = $_.Path
        $path -and ($folders | Where-Object { $path.StartsWith($_, [StringComparison]::OrdinalIgnoreCase) })
    }
}

$shortcuts = @(Get-ShortcutProcess)
function Get-GameProcess {
    Get-FolderProcess
    $shortcuts | Where-Object { -not $_.HasExited }
}

$games = @(Get-GameProcess | Sort-Object Id -Unique)
if (-not $games) { Write-Output 'No game is running'; exit 0 }
$closing = @($games | Where-Object { $PSCmdlet.ShouldProcess("$($_.Name) ($($_.Id))", 'Close') })
if (-not $closing) { exit 0 }

$closing | ForEach-Object { [void]$_.CloseMainWindow() }
$deadline = (Get-Date).AddSeconds($GraceSeconds)
while ((Get-GameProcess) -and (Get-Date) -lt $deadline) { Start-Sleep -Milliseconds 250 }
Get-GameProcess | Stop-Process -Force -ErrorAction SilentlyContinue -Confirm:$false
Write-Output "Closed: $(($closing.Name | Sort-Object -Unique) -join ', ')"
