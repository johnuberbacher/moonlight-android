# Closes the Steam game that's currently running. Meant as a Sunshine "Undo Command", which runs
# when a session is ended (not when a device just disconnects).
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
if (-not $folders) { Write-Output 'No Steam game is running'; exit 0 }

function Get-GameProcess {
    Get-Process | Where-Object {
        $path = $_.Path
        $path -and ($folders | Where-Object { $path.StartsWith($_, [StringComparison]::OrdinalIgnoreCase) })
    }
}

$closing = @(Get-GameProcess | Where-Object { $PSCmdlet.ShouldProcess("$($_.Name) ($($_.Id))", 'Close') })
if (-not $closing) { exit 0 }

$closing | ForEach-Object { [void]$_.CloseMainWindow() }
$deadline = (Get-Date).AddSeconds($GraceSeconds)
while ((Get-GameProcess) -and (Get-Date) -lt $deadline) { Start-Sleep -Milliseconds 250 }
Get-GameProcess | Stop-Process -Force -ErrorAction SilentlyContinue -Confirm:$false
