# Storywire hands-on evaluation

Use this plan to answer three questions. Can a listener **trust their place**,
**listen without a connection** and **recover from mistakes**? Record usability
and audio quality separately from functional correctness.

[Setup and automation](testing.md) · [Results sheet](evaluation.csv) · [Listening guide](listening.md) · [Release decision](#release-decision)

## Jump to a test area

| Cases | Area |
| --- | --- |
| P01–P12 | [Installation and playback](#installation-and-playback) |
| T01–T07 | [Bedtime and interruptions](#bedtime-and-interruptions) |
| D01–D10 | [Providers and offline playback](#providers-and-offline-playback) |
| Q01–Q08 | [Queue and automated downloads](#queue-and-automated-downloads) |
| L01–L08, I01–I03 | [Library, notebook and insights](#library-notebook-and-insights) |
| A01–A05, H01–H06 | [Audio, controls and devices](#audio-controls-and-devices) |
| B01–B08 | [Backup, migration and privacy](#backup-migration-and-privacy) |
| U01–U05 | [Accessibility, performance and usability](#accessibility-performance-and-usability) |

## Prepare a run

1. Make a private copy of the CSV for each build and device. Import as UTF-8 with comma separators. Duplicate rows for different sources, routes and repetitions. Keep the template unchanged. Freeze the header row and wrap the Action, Expected and Observed columns for easier reading. Use a unique run ID and record the build digest, OS/API, hardware, install type, network, output and settings.
2. Start with a clean installation. Capture defaults before changing anything. Reset context rewind, speed, profile, timer and queue options between unrelated cases. Use separate copies of the library for upgrade, removal and restore tests.
3. Run **Core** rows first. **Feature** rows exercise specific options. **Extended** rows need time, equipment or special data. Start Q08 and B06 early. A missing phone, server or week of observation means **Blocked** for that scenario.
4. For each row record **Pass**, **Fail**, **Blocked**, **Not run** or **N/A**. Explain exclusions. A pass requires the observed result, including the negative condition. Save exact time, part, audible phrase and before/after values wherever position matters. Report every failed attempt even if the retry passes.
5. Use one phone for normal listening. Switching servers, upgrading or restoring to another installation must preserve the intended local records. Never assume a remote progress sync.

### Coverage matrix

| Target | Exercise | Important limits |
| --- | --- | --- |
| API 24 minimum and a recent Android version | Fresh install, local playback, restart, permissions, upgrade, large text | On older versions run the import steps manually if the harness cannot grant notification permission |
| API 33+ physical phone | Motion, vibration, notification grant and denial, audio focus, Bluetooth, battery saver, locked screen | Record whether Android exposes the audio route. A route that cannot be identified limits the positive reconnect check |
| Compact phone and wide layout | Portrait, landscape, large display and font scales, dark/light themes, TalkBack | Include a long title, accented text, missing art, unknown duration and an empty list |
| Local, Plex, Audiobookshelf | Single and multi-part playback, history, restart, seeking, offline and removal | Run each applicable case per source. Test both providers together and two accounts with colliding item IDs |
| Speaker, wired output, Bluetooth, Android Auto | Audio profiles, controls, interruptions and reconnect | Use a stationary setup or desktop head unit. Record host, connection type and which controls the host exposes |
| Clean install, in-place upgrade, fresh restore | Compare the same inventory of books, positions, notes and downloads | Use the same signing identity for upgrades. Reinstalling starts a different test |

### Test library

Use media you control. Give each copy an audible identifier. Keep a reference
list of its filenames, durations, chapter boundaries, source alias and expected order.

| Alias | Prepare | Why |
| --- | --- | --- |
| A | **FoundationBook** from the [device harness](testing.md#full-emulator-workflow), three 20-second parts at 300, 450 and 600 Hz | Boundaries at 0:20 and 0:40. At 0:35 you should hear part 2, 15 seconds into that file |
| B | At least 30 minutes of speech with embedded chapters, known words at 2:00 and 12:00, quiet dialogue and pauses | Timer, recovery, speed, bookmarks, insights and profile comparison |
| C | A second local book, a differently narrated edition of B with a longer introduction, and a disposable copy with a missing part | Book switching, edition isolation and recovery from lost access |
| S | A series numbered 1, 1.5 and 3 on one library, plus volume 2 on another. Add known narrator and date metadata | Gaps, corrected order, smart filters, series downloads and notebook spoilers |
| R | On each provider, one downloadable multi-part title, one uncached title and an interrupted transfer. On separate connections reuse an item ID with different audio | Prove which source supplied the audio and which copy survived a disconnect. Use synthetic provider tests when collisions cannot be arranged live |
| X | A private backup folder, two copies of a valid ZIP, an older records-only JSON, a damaged copy and a target with conflicting progress | Preview, cancellation, merge policy and failure isolation |

For **every restart**, note whether the book was paused, playing, stopped or
already finished. For a paused restart with context rewind off use a five-second
tolerance and require the correct part. For an abrupt kill during playback,
compare against the last durable checkpoint. Record actual loss separately.
Use known media coordinates for seeks. Wall-clock time differs at other speeds.
Treat the numerical evaluation targets below as suggested acceptance criteria
unless an existing test or documented product behavior specifies the value.

## Installation and playback

| ID | Run | Action | Expected result |
| --- | --- | --- | --- |
| P01 | Core | On a clean installation decline notification access where offered. Cancel the file picker, then import A and B. | No ghost title or crash. Both books are usable without signing in. A shows three ordered parts totaling about one minute. |
| P02 | Core | Play A from zero without touching it. Record the audible changes and player labels. | One continuous session. Pitch and labels change together around 0:20 and 0:40. Time advances to the end without jumps, repeats or overlapping players. |
| P03 | Core | Pause A at 0:35. Skip back 30 seconds then forward 30. Scrub near both ends. | Return to about 0:05 in part 1 and 0:35 in part 2. Controls clamp at the start and end. No negative time or wrong track. |
| P04 | Core | Play B, open Library, inspect C, return via the mini-player, then explicitly play C. Switch back to B. | Browsing leaves B playing. Only an explicit playback action switches. Both resume from their own places and only one voice is audible. |
| P05 | Core | Set B to 1.5× at a point with 15 minutes left. Check remaining time and finish estimate. Switch books and relaunch. Clear the speed override. | About 10 minutes of listening remain. Only B inherits that override. Reset follows the global speed. Unknown durations do not produce invented estimates. |
| P06 | Core | Disable context rewind. Pause B mid-chapter and record the phrase. Force-stop, reopen and resume. Repeat after reboot and with A in part 2. | Correct title, part, speed and position within five seconds. Nothing starts playing just because the app reopened. |
| P07 | Feature | Enable context rewind. Resume B after a short break, five minutes, one hour and one day. Repeat after an explicit seek and with rewind off. | Eligible breaks replay 0, 10, 30 and 60 seconds respectively, bounded by zero. Explicit locations and disabled rewind keep their positions. |
| P08 | Core | Seek B to a chapter, use Undo, seek again and deliberately rewind. Pause and reopen. Inspect that book’s history. | Undo returns to the prior position. The intentional rewind survives. History shows the correct origin and destination without moving another book. |
| P09 | Core | Add two bookmarks in different parts, name or edit one, reopen, visit each and delete one. Repeat with another title. | Each bookmark returns to its own phrase. Deleting one leaves all other marks and the other book intact. |
| P10 | Feature | Finish A naturally. Replay it, stop midway, then finish again. Compare Home, History and insights. | Finished state leaves Continue Listening. Restart begins at the start. The second session can be resumed and both natural finishes remain distinguishable. |
| P11 | Extended | Revoke access to a disposable local file or remove a later part. Attempt playback and then play a good book. | A useful failure appears. The app stays usable. Valid titles and saved records survive. Restore file access and document the recovery path. |
| P12 | Extended | Background B, lock and unlock, rotate, return from Recents and simulate abrupt process loss on an emulator. Reopen after each event. | Background listening continues normally. A lost process does not restore a different book, jump ahead or erase history. Record last checkpoint and loss. |

## Bedtime and interruptions

Use B with enough time left to outlast the timer. For movement cases note the
phone model, placement, selected sensitivity, screen state and actual countdown.
Count successful intentional shakes and false triggers separately.

| ID | Run | Action | Expected result |
| --- | --- | --- | --- |
| T01 | Core | Start a five-minute timer while playing B. Lock the screen and observe the last 30 seconds. Resume manually afterward. | Volume fades gradually, playback pauses at expiry, and the next play uses the previous level. System volume stays unchanged. |
| T02 | Core | Expire a timer started past 12:00. Open Find my place, dismiss it, reopen after restart and test start, end and rewind choices on repeated runs. | Opening or dismissing does not seek. Start and end refer to the correct book. Five- and ten-minute offsets use the timer end and respect available audio. |
| T03 | Feature | On a phone, enable movement and vibration. Try Restart, +5, +10 and +15. Shake during the fade and twice well apart. | A recognized gesture applies one selected extension. Fade recovers, confirmation follows preference and original timer start is preserved. |
| T04 | Extended | Try five deliberate shakes at each sensitivity with screen off. Leave it on a bedside surface for ten minutes with normal incidental movement. Repeat with detection disabled. | Record detections out of five and accidental extensions. Low requires firmer motion than High. Disabled detection never extends a timer. |
| T05 | Core | Enable shake-to-resume. Try immediately after timer expiry and again after 30 seconds on a separate run. Repeat after a manual pause and after closing the grace window. | Only a timer-caused pause during the active window may restart the same title. Manual pause, dismissal and expired grace stay silent. |
| T06 | Core | Let a timer cross a file boundary. Cancel it during fade. Start another and explicitly switch books. Wait past its original deadline. | Crossing a part preserves the timer. Cancel restores volume. A switch cancels the old deadline. No later pause or resume affects the new title. |
| T07 | Feature | Pause for one minute during a running timer and resume at 1.5×. Compare the timer start, end and listening summary. | The countdown uses elapsed time. Listening time excludes the pause and remains distinct from media distance. Automatic timer points do not become manual bookmarks. |

## Providers and offline playback

Repeat the provider scenarios for Plex and Audiobookshelf. Keep a private,
redacted trace of **media byte requests** by book and part where possible.
Cover art, metadata refreshes and buffered audio can obscure which path played.
Use an uncached later part and a cold start to prove local availability.

| ID | Run | Action | Expected result |
| --- | --- | --- | --- |
| D01 | Core | Connect a test account. Enable one library, refresh, search and stream R. Enable another, filter by source and switch libraries. | Enabled books appear under the correct source. Search and filters follow selection. Seeking into a later part plays the right audio. |
| D02 | Feature | Try invalid credentials, an unreachable endpoint, expired authorization and a source that denies downloads. Correct each condition. | A clear, recoverable state is shown without secret values. Retry works when authorized. Other connections and local playback continue. |
| D03 | Core | Finish downloading R, run Check travel readiness and keep networking on. Reopen, play and seek to a different part while observing media requests. | Verified local audio is preferred immediately even online. No new audio stream is required. Verification counts only complete playable copies and reports known duration at 1×. |
| D04 | Core | Begin streaming an uncached multi-part R. Download it while it plays. Keep networking on past verification, then seek to an unbuffered part. Finally disable networking. | Handoff occurs on completion without a restart, wrong phrase, audible duplicate, speed reset or second session. New reads use the verified copy before connectivity drops. Playback continues offline. |
| D05 | Core | Disable Wi-Fi and mobile data. Force-stop and reopen offline. Play a verified download across parts, then try a metadata-only title and a partial download. | Verified audio plays without a sign-in. Other titles never claim offline readiness. A failed selection leaves the working title and progress recoverable. |
| D06 | Core | Interrupt a transfer with a network loss. Restore network, pause, restart the app, resume and finish. Cancel a separate transfer. | No partial copy becomes playable as a completed download. Paused work stays paused. Resume or retry finishes and verifies. Cancellation leaves the original source intact. |
| D07 | Feature | Use a disposable damaged download or run DownloadVerificationTest. Verify, repair online, verify again and restart offline. | Damage is detected. The failed copy is excluded from verified totals. Repair retrieves the right source and restores offline playback. Record which steps were manual. |
| D08 | Core | Use identical item IDs on two connections with different audible identifiers. Save different positions, marks and downloads. Disconnect one account while it has an unfinished transfer. | Source identities remain distinct. Disconnected incomplete work goes away. Verified audio and progress, local imports and the other account’s sessions, downloads and records survive. |
| D09 | Extended | On a storage-limited test image begin a transfer with less than 256 MiB free. Free space, retry and remove only the downloaded copy. | The storage warning allows recovery. Retry verifies successfully. Removing the copy frees managed storage without deleting remote originals, local files or unrelated records. |
| D10 | Feature | Reconnect a removed provider, refresh and inspect previously retained downloads. Seek into a retained book while offline. | No silent merging or progress transfer between connection identities. Retained copies remain playable even if the new listing is separate. |

## Queue and automated downloads

| ID | Run | Action | Expected result |
| --- | --- | --- | --- |
| Q01 | Core | Queue A, B and C. Use default sort and clear search. Move C above B. Reopen and check Favorites separately. Let A finish with autoplay off. | Order persists independently of Favorites. Sorting and searching do not change stored order. No automatic start or background download by default. |
| Q02 | Core | Enable autoplay. Finish A naturally. Repeat with an item marked finished, hidden or abandoned between A and the next title. Finish the last item. | The next eligible title starts once at its own progress. Ineligible titles are skipped. The end of the queue does not wrap. |
| Q03 | Core | Start outside the queue, then finish naturally. Repeat while a sleep timer is active. In another run manually pause near the end. | Without a timer, playback starts at the first eligible queue item. A timer or manual pause prevents an unintended next start. |
| Q04 | Feature | Delay loading a remote successor, then change queue order, switch books or start a timer. Try an unavailable successor offline. | A stale request never interrupts the newly selected book or defeats the timer. Failure leaves the player usable without a restart loop. |
| Q05 | Feature | Queue three unplayed remote titles. Choose Download ahead 2 from outside the queue. Start on metered data, then switch to unmetered. Advance the queue. | No automatic transfer on metered data. The next two eligible positions are covered. Advancing brings in the next candidate. Existing and paused copies are preserved. |
| Q06 | Feature | Disable queue downloads. Enable next-in-series fetching. Play S volume 1 around 79%, then past 80%. Allow progress to persist. | No early request. The next unstarted numbered volume in the same library is selected, including fractional numbers. Other connections receive no request. |
| Q07 | Core | Set a small automatic budget, including existing manual downloads. Try a title larger than remaining space. Raise the limit and resume. Cancel or remove a separate copy. | The automatic transfer cannot overrun the budget or publish a partial copy. Manual copies survive. A cancelled or removed title is not repeatedly fetched. |
| Q08 | Extended | Opt into cleanup. Finish two automatic copies and pin one via Keep offline copy. Include a manual download, import, retained disconnected copy and active title. Check before seven days and after all age conditions pass. Reopen with the test source connected. | Only the eligible unpinned finished automatic copy may be removed. Check seven days since activation, creation and last activity. Pinned, active, manual, disconnected and original files survive. Repeat with cleanup disabled. |

## Library, notebook and insights

| ID | Run | Action | Expected result |
| --- | --- | --- | --- |
| L01 | Core | Search by title, author, narrator and tag. Open a group, filter, sort, go back and reopen. Switch sources and clear the query. | Correct counts and scoped books. Back restores the directory. An empty result offers a way to recover. No duplicate listing for the same source identity. |
| L02 | Feature | In Organize add multiple shelves, tags, rating and a private review. Edit and reopen. Mark B hidden and C abandoned. Recover them through the Library menu. | Values persist. Hidden and abandoned books leave normal lists and suggestions. Recovery keeps their positions, notes and bookmarks. |
| L03 | Feature | Create a smart shelf for In Progress and 70–99%. Try 69%, 70% and completion. Add a download requirement, then rename or delete the rule. | Only books meeting every condition appear. Boundary values behave correctly. An empty shelf stays editable. Deleting a rule leaves its books intact. |
| L04 | Feature | Combine narrator, duration, time left, recently added and dormant filters using known metadata. Compare the result with a hand-counted list. | Unknown values do not satisfy numeric limits. A book exactly six hours long is excluded from Under 6 hours. Dates and narrator matches agree with the fixtures. |
| L05 | Feature | Correct S to 1, 1.5 and 3. Finish 1 and inspect Next in Series, possible gaps, completion and time left. Clear the correction. | Numeric order places 1.5 next. Volume 2 is a possible gap locally. A different library cannot fill it. Original metadata returns on clearing the override. |
| L06 | Core | Give both editions of B the same edition group, choose all sources, inspect Editions and play each to a different point. Unlink one. | Duration, source, available narrator and progress remain distinct. Linking and unlinking never transfer positions, notes or bookmarks. |
| L07 | Feature | Open Story notebook at 2:00, wait while playback continues and add a note. Add another at 12:00. Rewind, reopen, reveal, close and reopen. Edit, jump to and delete a note. | The first anchor stays at 2:00. Later content stays hidden until explicitly revealed. Reveal resets on close. Go to returns to the selected anchor. Other notes survive deletion. |
| L08 | Feature | Add notes in S to a finished earlier volume, unfinished earlier volume, later volume and identically named series on another source. Open the current volume’s notebook. | Only finished earlier numbered volumes from the same series and library contribute prior notes. Hidden or abandoned volumes stay out. |
| I01 | Core | Record the baseline in Today. On B with silence shortening off play 60 seconds at 1×, pause 30 seconds, seek forward five minutes, play 60 seconds at 2× and pause. | The increase is about two minutes listened and three minutes of audio. Neither the pause nor the skipped five minutes counts. Allow for display rounding. |
| I02 | Feature | Replay a passage, finish A twice naturally and check today, week, month and year. Inspect top authors and narrators. Set a daily goal, relaunch, then clear it. | Replayed audio counts again. Repeat finishes and distinct books are separated per period. Rankings reflect listening time and available metadata. The goal persists until cleared. |
| I03 | Extended | Record a session across local midnight. Use known history around week, month and year boundaries. Compare before and after each cutoff. | Only time within each period counts. No double counting of sessions. Record local time zone, locale, first day of week and any display rounding. |

## Audio, controls and devices

For audio comparisons use the same source, passage, route and playback speed.
Begin at low volume. Compare Original and one change at a time, then reverse
the order. Match perceived loudness before judging clarity. Use actual speech
in addition to tones. A silent emulator cannot establish listening quality.

| ID | Run | Action | Expected result |
| --- | --- | --- | --- |
| A01 | Core | Play B with Original. Try Bedtime, Driving, Study and One earbud. Save one book override, change the device default, switch books and clear the override. | Original starts unchanged. Only the selected scope changes. Overrides survive restart and clearing an override follows the device default. |
| A02 | Feature | Compare hushed speech, consonants, loud effects and music transitions with speech clarity and even volume separately. Try reduced gain, then a small boost at low output volume. | Quiet words remain intelligible. Record any harshness, clipping, pumping, hiss, clicks or loss of stereo balance. No abrupt full-volume burst when changing profiles. |
| A03 | Feature | With Study or silence shortening enabled, play a short pause, several seconds of true silence and a quiet spoken passage. Seek to a known phrase afterward. | Brief pauses and quiet speech survive. Long near-silence shortens. Resume and bookmarks refer to the original timeline. Record missed syllables and whether timing feels natural. |
| A04 | Feature | Use a stereo sample with different words on the left and right. Select One earbud. Listen to each side, then reset to Original. | Each ear hears both words in mono. Original restores separation. No unexpected gain jump, track change or lost position. |
| A05 | Extended | Change profile mid-sentence during a stream, then cross a part boundary and complete a download. Repeat at 1.75× with a timer fade. | Playback continues with the correct settings, clock and book. Fade and cancellation restore the intended level. Check for gaps and duplicated speech. |
| H01 | Core | Lock the phone. Try notification, headset and lock-screen pause, resume and skips. Set different back and forward intervals and toggle headset skip-by-time. | All surfaces control one session. Labels match the active book. Headset commands follow the selected behavior without accidental chapter jumps. |
| H02 | Extended | During B, cause an audio-focus interruption, then end it. Repeat after manually pausing. Unplug a wired headset. | Respect focus loss and intentional pause. No duplicate playback or unexpected speaker audio. Record the interruption type, return behavior and rewind. |
| H03 | Extended | On API 33+ test Bluetooth resume off, then on. Disconnect while playing and return the same identifiable output within five minutes. Repeat after six minutes, with a new device, changed book or prior manual pause. | Only an eligible disconnect and ready session on the original route may auto-resume. No surprise playback on a different route. Record hidden route identity as a limitation. |
| H04 | Extended | On a parked Android Auto host, browse offline with phone locked. Start from Downloads and Listen Later. Cross a part, use transport and supported bookmark actions, disconnect and reconnect. | Correct title, artwork when available, position and ordering. One audible session. Phone reflects car commands. Record host-specific unavailable controls. |
| H05 | Feature | Add and resize the home widget. Try play, pause, both skips, mark and the configurable widget timer. Change speed, switch books and reopen after process death. | Actions target the displayed book. Expanded view shows progress and speed-adjusted time left. A stale widget never controls a different title. |
| H06 | Feature | Try the mini-player, back navigation, interruptions and notification denial while opening another title. Rotate and return from the background. | Navigation and playback remain independent. No second player, wrong-book action, blocked controls or unexpected restart. |

## Backup, migration and privacy

Before these cases make an inventory for two titles. Record duration, track
order, exact progress, completion, speed, profile, bookmark and note counts,
saved lists, rules and verified download state. Use synthetic private strings
you can recognize. Review ZIP contents locally. Avoid uploading these files.

| ID | Run | Action | Expected result |
| --- | --- | --- | --- |
| B01 | Core | Create a full backup. Open a copy locally and inspect listening.json and records.json. Preview restore on the same device, then cancel. | Both entries are readable. No media payloads, passwords, session tokens or live timer are included. Cancellation changes no progress, settings or records. |
| B02 | Core | On a fresh installation reimport matching local files, reconnect providers, open corresponding remote books and restore X. Compare the inventory. Repeat the same restore. | Matching positions and records return. Lists and notes merge without duplicate IDs. Audio still needs its original files or downloads. Automation choices remain local. |
| B03 | Core | Change positions, settings and per-book audio after backup. Preview conflicts. Restore with replacement options off, then explicitly select position and settings replacement. | Existing positions and settings survive the first pass. Selected replacements apply on the second. Replacing loaded progress stops playback. Check both choices independently. |
| B04 | Core | Substitute a same-title edition with a different layout. Omit one source. Try a duplicate ambiguous local match and a colliding server item. Inspect Saved records. | No progress is assigned by title alone across incompatible copies. Unmatched items stay identifiable. Restoring the correct library permits a later retry. |
| B05 | Core | Try a truncated ZIP and an unsupported version on disposable data. Import a valid records-only JSON twice. | Bad input fails without destroying existing data. JSON restores records without replacing playback progress or preferences. Reimport does not duplicate identical records. |
| B06 | Extended | Schedule weekly backups in a private folder. Observe a scheduled run, a later run, revoked folder access and cancellation. | Each successful run creates a distinct readable ZIP. A failed write reports failure. Cancellation leaves older files intact. Record actual run times because background scheduling can be delayed. |
| B07 | Core | Install the previous signed build, populate the inventory, close it and install the candidate over it with the same signing key and compatible version code. Open offline first, then reconnect. | Upgrade preserves the inventory, including downloads, without clearing app data. Reconnect does not reset progress or leak records across accounts. A signing mismatch blocks this test. |
| B08 | Core | Review logs, notifications, exported records, error messages and screenshots from a failed connection and restore. Remove one test account, reopen and inspect remaining sources. | Credentials and authenticated URLs are absent from shared diagnostics. Removed credentials cannot start a fresh session. Other accounts and local records remain usable. |

## Accessibility, performance and usability

| ID | Run | Action | Expected result |
| --- | --- | --- | --- |
| U01 | Core | At large font and display sizes on a compact phone, import, play, set a timer, add a note and preview a restore. Repeat in landscape and on a wide layout. | Controls remain reachable, scrollable and readable. Confirm, cancel, back and error messages stay visible when the keyboard is open. |
| U02 | Feature | With TalkBack and then keyboard or switch navigation, locate Play, skip, seek, timer, bookmark and queue reorder. Repeat in dark and light themes. | Meaningful labels, logical focus order and announced state. No focus traps. Status and warnings remain understandable without color alone. |
| U03 | Extended | Compare an empty library and a large realistic catalog. Time cold start, first audible word, search, sort, group opening and cover loading for three runs each. | Record catalog size, median and worst time. Check responsiveness during indexing and active playback. Compare against the previous build on the same device and network. |
| U04 | Extended | Play two hours with the screen locked, including a boundary and a pause. Compare local Original, processed and streamed playback on matching runs. | No stall, crash, unexplained stop, duplicate service or runaway storage growth. Record battery percentage change, network bytes, position drift, temperature warnings and interruptions. |
| U05 | Feature | Ask a new listener to import, recover a missed sentence, prepare a book for a trip and set a bedtime extension. Give goals without naming controls. | Record which tasks finish independently, time, wrong turns, assistance and the listener’s own explanation of what will happen next. |

### Evaluate the experience

Use the same tasks and fixture passages on the current and candidate builds.
For U05, ask for permission before recording, avoid personal libraries, let
the listener stop at any time and withhold hints until they ask. Rotate which
build goes first. Keep observations separate from interpretations.

| Measure | How to report it |
| --- | --- |
| Task completion | Independent, assisted and unsuccessful counts out of all attempts. Record the step that required help. |
| Time and reliability | Median and worst seconds to audible playback and resume. Report absolute resume error, wrong-part count and failures per attempts. |
| Listening quality | Score speech clarity, natural pauses, comfort and consistency independently from 1 to 5. Note exact timestamps of clipped words, abrupt jumps or fatigue. |
| Confidence | Ask “What would play if you went offline now?” and “Where would you return tomorrow?” Compare predictions with actual behavior. |
| Cost | Report battery percentage points per hour, data transferred and storage change for the same passage, route and speed. Record background activity and charging state. |

For subjective scores use **1** for unusable, **2** for frequent disruption,
**3** for usable with friction, **4** for minor friction and **5** for
effortless. Report the range and number of listeners alongside any average.
A high audio score cannot compensate for lost progress. For timing comparisons,
report measured differences and retest outliers before attributing them to the app.

## Release decision

These are suggested review criteria for this guide. CI runs the checks in
[android.yml](../.github/workflows/android.yml). It does not run the full
device matrix or enforce a coverage percentage.

| Severity | Example | Recommended action |
| --- | --- | --- |
| S0 Critical | Credential exposure, destroyed originals, cross-account assignment or irreversible loss of saved records | Stop the affected test, preserve evidence privately and hold the release. |
| S1 Major | Reproducible startup crash, wrong book, failed verified offline playback, unusable restore, unexpected autoplay or a broken timer stop | Hold until fixed and the exact case plus related cases pass. |
| S2 Moderate | A broken secondary feature with a safe workaround or a significant usability regression | Record impact, workaround, owner and disposition before approval. |
| S3 Minor | Cosmetic alignment or wording issue with no blocked action | Track for follow-up with a screenshot where useful. |

- **Hold** for an open S0 or S1, a failed build, or a reproducible core failure.
- **Incomplete** when a core check or affected platform is untested or blocked. State the missing evidence. A skipped provider test cannot establish provider readiness.
- **Ready for review** when automated checks pass, applicable core cases pass, changed features have been exercised on relevant hardware and remaining findings have explicit dispositions. Record any pending extended tests and the risk accepted by the reviewer.

Report execution coverage as (Pass + Fail) divided by all applicable rows,
including blocked and unrun rows in the denominator. Report pass rate as
Pass divided by (Pass + Fail). Use “no executions” when that denominator
is zero. Separate per-device repeats from unique case coverage. Keep original
failures and append retests with new run IDs.

### Defect record

```text
Case ID and short title
Build digest / previous build / device alias / Android API
Source alias / network / audio route / relevant settings
Starting state and fixture
Numbered steps
Expected result
Actual result with title alias, part, elapsed time and audible phrase
Reproduction count / attempts and impact
Severity / safe workaround / redacted evidence reference
Owner / issue reference / fixed build / retest result
```

### Final evaluation

```text
Candidate and comparison build
Tester and date
Devices, providers and routes exercised
Build, lint, license, JVM, device and harness outcomes including skips
Core / Feature / Extended totals by status
Position error, offline results, timer reliability and audio observations
Independent task completions and recurring usability problems
Open issues by severity, blocked tests and untested risks
Decision, rationale, reviewer and next verification date
```
