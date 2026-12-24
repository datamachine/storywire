# Plex listening checks

Use a test library with a single-file audiobook and a multi-disc book. Record the phone model, Android version, build, and observed playback positions. Keep credentials and server addresses out of reports.

## Offline playback and resume

1. From an empty library, choose **Connect Plex**. Sign in, select a server, enable a library, and open both titles from **Library**.
2. Download both books. Interrupt one transfer by disabling networking, then reconnect and verify the transfer resumes and completes.
3. Enable airplane mode and turn off Wi-Fi. Close the app and reopen it. Start each download without contacting Plex or signing in again.
4. Play across a disc boundary with the screen locked. Pause with headset controls. Record the part, whole-book position, and speed.
5. With context rewind disabled, force-stop the paused app and reopen offline. Resume within five seconds of the recorded position in the correct part. Repeat after a reboot.
6. Reconnect to Plex and refresh the library. Verify that both downloads remain playable and progress stays intact.

## Switching books on two phones

Sign in with a different Plex account on each phone. Use the same book at different positions.

1. On the first phone, select **Library** from the player and inspect another book. The mini-player should still show the first title until you press Play.
2. Play the second book, then select **Recent** on Home. Open **History** for the first title. Verify the positions belong to that title and resume it from its saved place.
3. Try opening an undownloaded title offline. Verify the error can be dismissed and a downloaded book still plays. Check that a failed switch did not move the unavailable book to the top of Recent.
4. Reopen the first title on the second phone. Confirm its position, history and downloads remained independent.

## Android Auto acceptance criteria

These checks need Android Auto support. Use a parked vehicle or a desktop head unit.

- Launch Storywire from the car with the phone locked and offline. Browse downloaded books and resume the current title.
- Pause, resume, and skip across a part boundary using car controls. Check the title, artwork, and elapsed position.
- Disconnect and reconnect the head unit. Confirm the phone and car agree on the active book and position and only one player is audible.
