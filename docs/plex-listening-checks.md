# Plex listening checks

Use a test library with a single-file M4B audiobook (with embedded chapters)
and a multi-disc book. Record the phone model, Android version, build, and
observed playback positions. Keep credentials and server addresses out of reports.

## Offline playback, chapters and resume

1. From an empty library, choose **Connect Plex**. Sign in, select a server, enable a library, and open both titles from **Library**.
2. Start streaming the single-file M4B and confirm its embedded chapters appear in Now listening and persist in Book details. While streaming the multi-disc book, start its download and confirm playback continues seamlessly into local audio once verification finishes.
3. Download both books. Interrupt one transfer by disabling networking, then reconnect and verify the transfer resumes and completes.
4. Enable airplane mode and turn off Wi-Fi. Close the app and reopen it. Start each download without contacting Plex or signing in again.
5. Play across a disc boundary with the screen locked. Pause with headset controls. Record the part, whole-book position, and speed.
6. With context rewind disabled, force-stop the paused app and reopen offline. Resume within five seconds of the recorded position in the correct part. Repeat after a reboot.
7. Reconnect to Plex and refresh the library. Verify that both downloads remain playable, embedded chapters stay intact, and progress is unchanged.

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
- In **Chapters**, choose a named marker after a prologue. Check its title and countdown, then change speed and verify the updated finish estimate.
- Save a bookmark, move away and open it from **Bookmarks**. Switch books and check that the first book’s marks disappear.
- Check **Up Next** against Listen Later. Play the next book and check that its saved position is restored.
- Interrupt an undownloaded stream, seek past the buffer and restore connectivity. Check the position and speed. Repeat with a pause during the interruption and confirm playback stays paused.
- Send exact and ambiguous voice queries. Only a unique match should start playback.
