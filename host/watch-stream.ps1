# Closes the running Steam game when nobody has been streaming for a while. It covers every way of
# leaving: switching apps, locking or turning off the device, a dead battery or lost Wi-Fi.
#
# Meant as a Sunshine "Do Command", with -Start so that Sunshine doesn't wait for it. It keeps
# running in the background, and does nothing until a stream has started and then stopped.
# Keep it in the same folder as close-steam-game.ps1.
param(
    [switch]$Start,
    [int]$IdleSeconds = 120,
    # Sunshine only listens on its video port during a stream. This is its main port (47989) + 9.
    [int]$VideoPort = 47998,
    [int]$PollSeconds = 5,
    [string]$CloseScript = (Join-Path $PSScriptRoot 'close-steam-game.ps1'),
    [string]$LogFile = (Join-Path $env:TEMP 'watch-stream.log')
)

if ($Start) {
    Start-Process powershell.exe -WindowStyle Hidden -ArgumentList (
        '-NoProfile -ExecutionPolicy Bypass -File "{0}" -IdleSeconds {1} -VideoPort {2} -PollSeconds {3} -CloseScript "{4}" -LogFile "{5}"' -f
        $PSCommandPath, $IdleSeconds, $VideoPort, $PollSeconds, $CloseScript, $LogFile)
    exit 0
}

# Only one watcher is needed per port, and it outlives individual sessions
$isFirst = $false
$mutex = New-Object Threading.Mutex($true, "Local\watch-stream-$VideoPort", [ref]$isFirst)
if (-not $isFirst) { exit 0 }

function Write-Log($message) {
    "$(Get-Date -Format 'yyyy-MM-dd HH:mm:ss') $message" | Out-File -LiteralPath $LogFile -Append -Encoding utf8
}

function Test-Streaming {
    $listeners = [Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveUdpListeners()
    return [bool]($listeners | Where-Object { $_.Port -eq $VideoPort })
}

'' | Out-File -LiteralPath $LogFile -Encoding utf8
Write-Log "Watching for streams on port $VideoPort"
$wasStreaming = $false
$idle = $null   # A stopwatch that runs from when a stream stops until the game is closed

while ($true) {
    try {
        if (Test-Streaming) {
            if (-not $wasStreaming) { Write-Log 'Stream started' }
            $wasStreaming = $true
            $idle = $null
        }
        elseif ($wasStreaming) {
            Write-Log "Stream stopped. Closing the game in $IdleSeconds seconds unless it's resumed."
            $wasStreaming = $false
            $idle = [Diagnostics.Stopwatch]::StartNew()
        }
        elseif ($idle -and $idle.Elapsed.TotalSeconds -ge $IdleSeconds) {
            $idle = $null
            $result = & $CloseScript | Out-String
            Write-Log "Time's up, ran the close script. $($result.Trim())"
        }
    }
    catch {
        Write-Log "Error: $_"
    }
    Start-Sleep -Seconds $PollSeconds
}
