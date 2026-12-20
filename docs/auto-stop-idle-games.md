# Auto-stop idle games

Status: built, but on the PC instead of in the app. `host/watch-stream.ps1` closes the game
2 minutes after streaming stops, so it also works if the device is off or offline. The
app-side design below was not used.

## Problem

Locking or backgrounding the device ends the stream but leaves the game running
on the PC, potentially for days, adding bogus playtime.

## Why it happens

- `Game.onStop()` calls `stopConnection()`, which only disconnects. The host
  treats that as a pause.
- The game is only asked to close by `NvHTTP.quitApp()` (`/cancel`), which is
  currently reached from the manual "Quit" menu items.
- No Sunshine option to quit an app after a client disconnects was found
  (part of its config reference was only checked via a summary).

## Proposed design (app side)

1. When the stream stops, save the host details and app ID, and set an alarm for
   N minutes (`AlarmManager.setAndAllowWhileIdle`, so it can fire in Doze).
2. Resuming a stream cancels the alarm.
3. When it fires, check that the host is still running the same app, then call
   `quitApp()`. Retry a few times if the network is unavailable.
4. Settings: on/off and delay.

This covers lock, Home, and TV standby. Picture-in-picture keeps streaming, so
it does not start the timer.

## Limits

- **Detached launches:** Sunshine's quit ends the app's `cmd` process group and
  runs its undo commands. It does not kill `detached` commands, including
  `steam://rungameid/...` entries. Those need an undo command that closes the game.
- **Device offline:** a dead battery, lost Wi-Fi, or a force-stopped app means the
  quit never arrives. Only a watchdog on the PC covers this.
- **Unsaved progress:** quitting can force-close the game.
- **Other devices:** the quit could end a session that another device has since
  resumed with the same game.
- **Awake but idle:** a stream left open on screen is not covered; that would need
  a separate no-input timer.

## Open questions

- How are games launched on the host (Steam Big Picture, per-game entries, Playnite)?
- What delay? Suggested default: 10 minutes.
