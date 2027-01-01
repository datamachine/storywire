# Listening with Storywire

[Connect your books](#connect-your-books) · [Find your next book](#find-your-next-book) · [Listening profiles](#listening-profiles) · [Speed and place recovery](#adjust-speed-and-recover-your-place) · [Sleep and bedtime](#sleep-and-bedtime) · [Offline listening](#switch-books-and-listen-offline) · [Devices and widgets](#headsets-android-auto-and-the-home-screen) · [Backups](#protect-listening-records)

## Connect your books

On a new installation, use the buttons on Home. To add another source later,
use **+** on Home or **Settings → Manage remote sources**.

| Source | Setup |
| --- | --- |
| Local files | Select an audiobook or a folder in the Android picker (MP3, M4A, M4B, AAC, OGG, OPUS, FLAC, WAV). Grant access and keep the original files in place. Number tracks in playback order. |
| Plex | Choose **Connect Plex**, authorize in the browser and select a server. If the tab stays open, close it to return. Enable the music library that holds your audiobooks, then choose **Open library**. |
| Audiobookshelf | Enter the server URL and your account credentials. Select the libraries you want to browse. |

For a new Plex server with one library named Audiobooks, Storywire selects it
automatically. Plex music albums represent books and tracks represent audio files.
You can enable more than one server. The source name distinguishes titles with
the same name.

When you select a Plex server, Storywire checks its secure addresses for a
library response. It tries local and direct connections first and can use a
Plex relay. After changing networks, use **Reconnect** in **Manage remote
sources** to try the saved addresses again. If you connected with an older
version or the server address changed, choose **Add Plex** and select the same
server to update its addresses. Your enabled libraries stay selected.

If a library appears empty, check the account, server and enabled libraries.
Clear search, select **Titles** and reset the playback filter to **All books**.
Use Refresh while connected. A server address must be reachable from the phone.
Prefer HTTPS. An HTTP connection can expose credentials and audio in transit.

### Sync progress with Audiobookshelf

Progress stays on this device first. For an Audiobookshelf connection, turn on
**Sync progress with server** in **Manage remote sources** to pull and send
listening positions directly with your own server. It is off by default for
every connection; Plex progress sync is not available yet. Turning it on checks
each book without immediately overwriting either side. Playing, pausing and
seeking work offline. Changes queue for the next connection, including seeks
and history restores made while paused. Background imports leave the order of
recently played books on this device unchanged.

If a previously synced server position disappears, Storywire keeps your place
and offers a retry. An explicit reset to the beginning on the server still
counts as a change.

If both this device and the server moved since the last check, Storywire keeps
your local place and shows **Server has a different position** on book details
and in the player. Choose **Keep this device** or **Go to server position**.
Messages on book details explain when sync needs a retry or fresh sign-in.
Bookmarks, story notes, listening history, shelves, ratings, reviews and
listening profiles remain device-only. Turning sync off clears queued sync
changes and conflict notices without changing your local progress. Removing a
connection also removes its local sync queue and conflict notices while
preserving progress for books you kept offline.

## Find your next book

Use the search bar on Home to search across local and enabled remote books by
title, author, series, narrator, genre, collection, tag, shelf or release year.
Title matches and downloaded copies appear first.

Use the view menu at the top of Library to browse by directory or shelf. Search
within a directory or use **A–Z** to jump to a letter. Tap a group to see its
books. Back returns to the directory. The app remembers the view and its sort
and filter choices.

On book details, tap the author or series name to see matching books in Library.
The series number shows the book’s place in the series.

Home shows up to 12 titles per shelf. **See all** opens the longer list.
Recently Added sorts local imports by import time and server titles by the
date they were added to the server, newest first. Android Auto uses the same
order. Recently Released uses publication metadata. Missing dates can exclude
a title from these shelves.

Next in Series looks for the next available numbered installment after a
completed book in the same source library. Starting a later book suppresses
that suggestion. More From Your Authors uses listening activity. Rediscover
rotates unplayed books outside your queue daily.

### Personal shelves and series

Tap **Organize** in book details. Separate shelf names and tags with commas.
You can also rate a book, write a private review or correct its series name
and number. Use a decimal for a short story between volumes, such as 2.5.
Clear a correction to return to the original metadata. Series summaries show
completion, known time left and possible missing whole numbers by source.
Alternate narrations retain their own progress and count separately.

Select **My shelves**, **My tags**, **Hidden** or **Abandoned** in the Library
view menu. Hidden and abandoned books leave regular lists and recommendations.
Open the corresponding view and change the book's status to bring it back.

In **Smart shelves**, choose **New smart shelf**. Give it a name and combine
filters. For example, choose In Progress and set the minimum progress to 70
and maximum to 99. Every condition must match. Use **Edit shelf** to change
a rule even when the shelf has no matches.

### Compare editions

In **Organize**, enter the same edition group for each copy. Open **Library →
Editions** and select the group. Choose all sources to compare copies on
different servers. The list shows each copy's duration, progress, source and
available narrator information. Removing the group name unlinks that copy.
Progress, notes and bookmarks stay with the original book. Chapter layouts
can differ, so switching editions does not copy a position.

### Story notebook

Open **Now Playing options → Story notebook**. **Add** anchors a character,
place or topic to the time you opened the notebook, even if playback
continues while you type. Tap **Go to** to revisit that position. After
rewinding, later notes stay hidden unless you choose **Reveal future notes**.
Closing the notebook resets that choice. Notes from finished, earlier
numbered volumes in the same series and library appear below the current
book's notes. Open the original volume to edit those entries.

### Queue and automatic downloads

In **Listen Later**, clear search and use the default sort to move books up
or down. **Queue settings** offers three independent options, all off initially.

- **Play next automatically** advances to the next unfinished title. Playing
  outside the queue starts at the top. An active sleep timer prevents autoplay.
- **Download ahead** keeps up to ten upcoming queue positions ready. **Next
  in series at 80%** requests the next unstarted installment in the same
  source library. Both require an unmetered connection. The default 2,048 MiB
  limit counts all offline downloads and applies to automatic transfers.
  After cancelling or removing a download, use Download to fetch it manually.
- **Clean up finished downloads** waits at least seven days after activation,
  download and last listening activity. It only removes completed automatic
  downloads from connected sources. Choose **Organize → Keep offline copy**
  to protect one. Manual downloads and original imports stay on the device.

### Listening insights

Open **History → Listening insights** for today, this week, this month or
this year. Estimates use recorded sessions and checkpoints. Elapsed time
counts listening intervals. Audio covered counts the duration played at
the selected speed, including repeated passages and excluding seek jumps.
The two numbers can differ. Finishes appear separately for each listen.
The Today view lets you save a daily goal in minutes. Clear it to disable it.

### How metadata affects browsing

- Plex series come from numbered sort or display titles such as `Northern Lights, Book 10 - First Snow`. Dated issues can group by publication.
- Some Plex audiobook agents put narrators in Style tags. Storywire reads those tags, album collections and smart collections with one album mood rule. More complex smart rules are unsupported.
- A book can appear in several genres. Books with no genre appear in Uncategorized.
- Chapter support varies by file. Storywire extracts embedded M4B/ID3 chapter markers on local import and also reads them during playback of single-file remote or offline books when the server does not supply chapters. Without markers, each audio file counts as one chapter. Book details and the player show a chapter list only when there are at least two chapters. The list can appear after playback starts if Storywire discovers embedded markers.

## Listening profiles

Open **Now Playing options → Listening profile**. Select **This book** or
**Device default**, pick a starting preset and tap **Save**. **Use device
default** clears an individual override. Presets are selected manually.

- **Original** leaves the audio unchanged. This is the initial default.
- **Bedtime** reduces gain and evens out louder and quieter passages.
- **Driving** adds speech clarity and evens out volume.
- **Study** emphasizes speech and shortens long stretches of near-silence.
- **One earbud** mixes the left and right channels into both ears.

You can change each effect and adjust gain from −12 to +6 dB. Start with
low listening volume when trying a boost. Silence shortening can change
dramatic pauses. Time estimates use playback speed and cannot predict how
much silence will be skipped.

## Adjust speed and recover your place

In Now listening, drag the bar to seek within the current chapter. **Previous**
restarts the chapter. At the start or during the first second of playback,
it jumps to the previous chapter. **Next** jumps to the next chapter.
The player and chapter list keep the chapter titles supplied with the book. If a prologue,
author’s note and introduction precede **Chapter 1**, the fourth entry still
reads **Chapter 1**. Without embedded markers, navigation uses individual
files. Unnamed entries use a label such as **Track 4 of 48**. Book time
remaining appears separately.

When a skip needs time to load, a spinner appears inside the play button
so the skip controls stay in place.

The Chapter and Book rows update together once per listening second.
Elapsed time follows the audio, so it can skip a second at faster speeds or
repeat one at slower speeds. Remaining time counts down in listening time.
Tap the speed in Now listening and drag the slider, tap a quick preset
(**1×**, **1.25×**, **1.5×**, **1.75×** or **2×**), or tap **−** and **+** to
set per-book speed from **0.25× to 4× in 0.05× steps** (**0.5× to 3×** during
scheduled bedtime). Release the slider to apply. Choose **Use default speed for
this book** to follow **Settings → Playback → Default speed** again. Turn on
**Settings → Playback → Show finish times** to see when the current chapter
and the whole book will finish. Estimates assume continuous playback at
the current speed and hide when paused. This setting is off by default.

Immediately after scrubbing, skipping, jumping to a chapter, context
rewinding, using sleep recovery or seeking from external controls, a temporary
**Undo** bar appears in Now listening. Tap **Undo** to return to your prior
position and playback state. The bar stays visible longer if Android
accessibility timeouts are extended.

In **Bookmarks**, each row shows the saved position and the local date and
time you created the bookmark. Tap **Go** to return to that position. Tap
the pencil to read the full note or edit it. Edits keep the original timestamp.

For older moves, open **Now Playing options → Listening history**.
**Saved positions** opens first. When the latest position change can be
reversed, the **Previous position** card shows where you moved from and to.
Tap **Go back to …** to return there; the player opens paused and the move is
recorded so you can return again.

**Saved positions** groups places under Today, Yesterday and Earlier. Times
use the whole book clock when available. If earlier file lengths are unknown,
the label names the chapter and shows the time within it. Opening session details
keeps the list and its scroll position intact.

Tap the play button to preview up to 12 seconds. The active row is highlighted
and shows a countdown. Previewing the current book pauses it. If another book
was playing, it resumes when the preview ends unless playback was stopped or
paused. A remote sample may use data if there is no verified download. Use
**Go** to move playback there and open the player paused.

**Sessions** shows listening time excluding pauses, alongside the recorded
positions. Open a session to inspect moves, including Audiobookshelf updates,
expand grouped auto-saves, and preview or go to individual positions. Use
**Clear history…** in the top menu to delete this book's saved positions and
sessions; bookmarks and your current listening position stay. Listening
insights no longer include the cleared sessions.

Removed books keep their history in **Settings → Saved records**. Open a saved
record to review it, or choose **Relink book** to enable preview and **Go**.

Context rewind is on by default and can be turned off in Settings. It replays
10 seconds after a break of at least five minutes and under an hour, 30 seconds
after a break of at least an hour and under a day, and 60 seconds after a day
or more. It is skipped after an explicit position change and when a book is
complete.

## Sleep and bedtime

Open **Settings → Playback → Bedtime defaults** to set local start and end
hours, player brightness, speed and volume. The schedule can span midnight.
It applies automatically during those hours and leaves phone volume alone.
Start a sleep timer separately when you want playback to stop.

Use **Now Playing options → Book preferences** to change the two skip intervals,
give this book separate shake settings or customize bedtime. Tap **Save**.
**Reset skip and bedtime preferences** followed by **Save** returns this book
to device defaults. Edit shake behavior in **Timer**.

In **Timer**, choose a duration or stop at the end of the current chapter
or one of the next two. Books without chapter markers use known file
boundaries. A chapter stop follows the position through pauses and speed
changes. Extending it switches to a timed countdown. While a timer is active,
tap **+5 min** in the timer menu to add five minutes without shaking the phone.
With **Extend with headset** enabled, a Next media key event adds five minutes
while the timer is active. Some controllers send a navigation command instead.

**Timer** saves a separate position for this book. Shaking to extend keeps the
original position. Audio fades over the last 30 seconds and pauses at expiry.
Switching books cancels the timer. Starting another timer for the same book
replaces its saved timer positions.

Before starting a timer, enable **Shake to extend** to restart the countdown
or add 5, 10 or 15 minutes to the time left. Give the phone a quick back-and-forth
shake. Choose Low sensitivity for a firmer shake or High for a lighter one.
Enable **Vibrate on extension** for a short pulse when a shake or headset
button extends the timer. Android notification vibration settings and Do Not
Disturb can silence it. These choices are saved for future timers. Changes made
during a countdown apply to the next timer.

**Shake to resume within 30 seconds** is optional. If the timer paused playback,
a shake during that window resumes the same book and starts the selected extension.
A book you paused yourself stays paused. Choose **Stop listening for shakes** in
the timer menu to close the window early.

After expiry, tap **Find my place** to open **After your timer** and return to
the start or end of the timer, or go back five or ten minutes from its end.
Rewind options depend on known file lengths. Opening the choices leaves
playback in place; **Close** keeps your current position. Choose **Open
listening history** to inspect saved positions. You can also reach the choices
through **Timer** after dismissing the reminder or restarting the app. Timer
positions are separate from exported bookmarks and history.

## Switch books and listen offline

Choose **Play** or **Resume** in book details. Use the mini-player to
return to the active book. Its progress bar on book details follows live playback.
Tap the bar or elapsed time to open the player without changing playback.
Tapping another book’s saved progress resumes that book in the player.
Open a book's **History** to inspect its saved positions and sessions.
Context rewind can move the resume point back slightly.

In Now listening, tap the title or choose **Now Playing options → Book details**
to open the active book without interrupting playback. For remote books, tap
**Download** in the player or on book details. Once queued, tap the download
icon in the player to check progress or manage the transfer. The default policy
waits for an unmetered connection. Wait for **Available offline** before
going offline. Book details shows the size of the offline copy beside the
checkmark. Tap the trash icon and confirm to remove just the downloaded audio.
In Downloads or book details, choose **Delete partial download** to discard an
unfinished transfer and keep your listening progress. Deleting local audio
works while signed out. If a transfer needs fresh credentials, **Sign in to
continue download** opens the provider’s sign-in flow. After signing in,
choose **Resume download**. For a queued download or one waiting for Wi-Fi,
choose **Cancel download**. The player uses verified local audio first.
Cached titles and covers alone do not provide offline audio. When a download
finishes during direct playback, the player switches to the verified files
at the current read position. This works while the network is still available.

Before travelling, open **Downloads → Check travel readiness**. The last check shows
how many downloads passed, their known duration at normal speed and the storage
they use. Expand the last check to see missing or damaged files, chapter lists
and cover availability. Recheck after changing downloads. The
storage summary separates completed audio from temporary files. Use **Repair**
while connected to download a damaged book again.

Removing a connection stops its transfers and sessions. It removes credentials,
the source index and incomplete downloads. Verified downloads and their associated
progress remain. Adding a removed server creates a new connection, so earlier
downloads can remain separate. Removing a connection leaves the server's files intact.

## Headsets, Android Auto and the home screen

The phone’s media card shows the book title, then the chapter or track,
elapsed position and listening time left in that section. The countdown
accounts for playback speed and appears only when the duration is known.
For a single file without chapters, both times refer to the whole book.
While Android Auto is connected, the phone shares the car’s countdown-first layout.

Set **Skip back** and **Skip forward** separately in **Settings → Playback**.
Enable **Skip by time** to use headset next and previous buttons for those
intervals instead of file changes. The context rewind setting also applies
after eligible audio focus interruptions.

On Android 13 or later, you can opt into **Resume on Bluetooth**. After a
disconnect pauses playback, the same identifiable audio output must return
within five minutes with the same book loaded. If Android hides the route or
the player is no longer ready, press Play yourself.

Android Auto offers Continue Listening, Downloads, Listen Later, Favorites,
Recently Added, Authors and Series. Book lists and the player show cover art
when available. Storywire checks the cover saved with the book before asking
the server, so downloaded books can show their art offline. If neither copy
is available, Storywire creates a jacket with the book title. Use **Search**
to find a title, author or series across your visible library.

Open **Chapters** to jump to a named chapter or file in the active book.
**Bookmarks** lists saved places newest first, with the playback position
and the date and time each bookmark was created. Selecting one starts
playback there. Storywire hides bookmarks that no longer match the audio
layout and keeps bookmark notes off the car display. Tap **Bookmark** in
the player to save a position and see a brief confirmation.

**Up Next** shows unfinished books after the current one in Listen Later
order. If the current book is outside the queue, it starts at the first
eligible book. Tap **Next book** to play the first entry immediately.
This control appears only when another book is available. The car may put
these lists under **More** and player actions in the overflow menu.

On connection, Storywire keeps the current book. If the player is empty,
it prepares the most recent available unfinished book at the saved position,
respecting context rewind. Playback waits for a play request from you or the car.

In the Maps dashboard and full player, the subtitle starts with the time left
in the chapter or track, followed by its name and, when space permits, time left in
the book. Times account for playback speed and appear only for known durations.
The subtitle shortens “Chapter Twelve” to “Ch. 12” and shows “Chapter 12 –
The Discovery” as “The Discovery”. The chapter browser keeps the full title.
Enable **Settings → Playback → Show finish times** on the phone to see an
estimated finish clock time.
The full player’s timeline shows the current file. Back and forward use your
configured skip intervals, even across files. **Skip by time** still controls
the headset keys independently.

The full player also offers **Previous chapter** and **Next chapter** for
books with chapter markers or multiple files. Previous restarts the current
chapter. Tap it again at the start or within the first second of playback
to go back one chapter. Next moves to the next marker or file.

Tap **Playback speed** to cycle through 1×, 1.25×, 1.5×, 1.75× and 2×.
The selection applies to the current book or its active bedtime speed
override. The new speed appears first for three seconds. After that, speeds
other than 1× appear at the end of the subtitle when space permits.

During short network interruptions, Storywire retries the current stream
automatically. If the server stays unreachable, open **Downloads** to
choose a verified offline copy.

Voice search intents (`MEDIA_PLAY_FROM_SEARCH`)
resume the last book when no query is given or start a unique matching title.
The phone manages playback and downloads.

Add **Storywire** through your launcher's widget picker. Tap the title to open
the app. Taller widgets also show the current chapter or track. The controls
skip, play or pause, save a bookmark and toggle a timer.
It defaults to 15 minutes. Change **Widget timer** in bedtime defaults
or book preferences. Resize vertically to show artwork, a progress bar and
remaining listening time at the selected speed.

## Protect listening records

Use **Settings → Backup and restore → Back up** to save a ZIP with positions,
queue, favorites, personal shelves, smart filters, reviews, ratings, tags,
series corrections, edition groups, story notes, bookmarks, history, daily
goal, listening profiles, book speeds and playback, sleep and appearance
preferences. Keep the file private. It excludes credentials, audio, live timer
state and connection settings. Choose a private on-device folder to enable
weekly backups. Each run creates a new file. Stopping the schedule leaves
existing files in place. Android cloud backup and device transfer are disabled
for Storywire, so use this backup and restore flow to move records between
devices.

On a new phone, reimport local files and reconnect servers before restoring.
Open the remote books you want to restore so their part information is cached.
Choose **Restore** and review the match and conflict counts. Local books need
a matching layout and either the same ID or a unique title and author match.
Remote matching also uses server, user, library and item identity. A changed
server address can prevent a match if no stable server identifier is available.

Saved lists and story notes merge. Select the settings restore option to
restore audio choices. Existing book profiles and same-name smart shelves take
priority. Queue automation stays local to each installation. Existing positions
and preferences are kept unless you select their replacement options. Applying
a position for the loaded book stops playback. Unmatched positions are skipped.
Review unlinked bookmarks and history in **Saved records**. Keep your ZIP so
you can retry after adding books.

**Export** and **Import** still support records-only JSON files. They do not
replace playback progress or preferences.
