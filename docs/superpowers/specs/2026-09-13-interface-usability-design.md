# Omnitome interface usability and visual refinement

Status: proposed design. This document addresses the September 13 screenshot review; it does not implement UI changes.

## Purpose and direction

Make Omnitome feel like a considered audiobook companion: calm, literary, easy to browse, and dependable during listening. Retain the paper background, forest-green accent, and serif book titles. Improve composition, action clarity, and consistency across the existing Android Compose app.

The primary journey is finding a book, starting or continuing playback, and returning to a listening position. Downloads, account configuration, and personal records support that journey without dominating it.

Three approaches were considered:

1. **Coordinated editorial refinement — selected.** Preserve the identity, redesign the problematic compositions, and share presentation rules across screens. Addresses all findings without introducing a new navigation model.
2. **Small styling fixes.** Adjust spacing and colors in place. Lower initial effort, but leaves competing actions, weak browsing, and oversized dialogs unresolved.
3. **Full navigation and brand redesign.** Introduce new primary destinations and a new visual language. Larger scope with little evidence from these screenshots that it is necessary.

This design covers presentation and interaction within existing capabilities. It excludes new media sources, account models, server progress synchronization, listening-time analytics, download-engine changes, and record-storage changes. It does not add a bottom navigation bar or require new artwork assets.

## Evidence and coverage

All 29 images in [artifacts/screenshots](../../../artifacts/screenshots) were reviewed. They show one light-theme Android capture configuration and a narrow sample of books. They establish visible problems, not behavior on every device. Filenames are not proof of captured state: screenshot 18 shows bookmark confirmation rather than an open editor, and screenshot 20 does not show an open options menu.

| Finding | Evidence | Design response | Priority |
| --- | --- | --- | --- |
| F1: player feedback consumes excessive space; bottom actions appear clipped | 16, 18, 20 | Adaptive player composition, compact feedback, explicit inset ownership | P0 |
| F2: playback and download actions are ambiguous | 22–24 | Independent labeled state groups and shared playback state | P0 |
| F3: remote catalog is sparse and difficult to scan | 10–13 | Cover-led tiles, compact search and source selection, quiet sync status | P1 |
| F4: connected empty library hides the next step | 01, 09 | Connection-aware onboarding and labeled browsing access | P1 |
| F5: details composition wastes space and overemphasizes secondary actions | 15, 22–23 | Centered book identity, primary playback action, compact supporting navigation | P1 |
| F6: selection dialogs are oversized and truncate distinguishing content | 17, 19 | Compact speed sheet and readable chapter sheet | P1 |
| F7: settings copy and connection recovery are overly technical; keyboard layout crowds system UI | 02–08, 25–26 | Dedicated connection flow, actionable messages, keyboard/inset verification | P0 for overlap; P1 for organization |
| F8: typography, surfaces, shapes, and icon treatments are inconsistent | Throughout | Shared visual roles and reusable components | P1 |
| F9: records, bookmarks, and history expose administrative language | 27–29 | Readable location labels, explicit export scope, recovery-first history | P2 |

P0 means address first because the finding affects core controls or understanding state. P1 establishes the coherent browsing and listening experience. P2 finishes supporting screens; it remains required for this design to be complete.

## Shared visual system

Use the existing theme as the starting palette. Define component roles centrally rather than assigning unrelated colors per screen.

| Role | Proposed treatment |
| --- | --- |
| Page and resting app bar | Existing Paper `#F7F5F0` in light mode; existing dark background in dark mode |
| Sheets, grouped settings, mini-player | Theme surface-container roles with restrained tonal separation |
| Primary action | Forest `#2E5A43`, using its paired foreground; existing light-green primary in dark mode |
| Supporting text | Theme on-surface-variant, never arbitrary opacity on body text |
| Selection | Subtle primary-container fill plus checkmark or selected semantics |
| Error/destructive action | Theme error roles and explicit words explaining the action |
| Accent | Existing amber used sparingly; avoid assigning beige fills to every secondary control |

Typography roles: serif for the Omnitome wordmark, book identity, and empty-state headline; sans-serif for screen titles, controls, section labels, and metadata. Starting sizes are 22sp for screen titles, 28–32sp for featured book titles, 18sp for section headings, 16sp for body text, and 14sp for supporting metadata. Allow text scaling and wrapping; these are baseline tokens, not fixed-height constraints.

Use a spacing scale of 4, 8, 12, 16, 24, and 32dp. Default horizontal margins are 16dp on compact screens and 24dp where width permits. Related content uses 4–8dp gaps; distinct groups use 24–32dp. Remove large empty gaps inside functional groups without shrinking touch targets.

Use 12dp corners for artwork and compact surfaces, 16dp for search fields and grouped containers, and 24dp top corners for sheets. Reserve pill shapes for primary buttons and compact filter chips. Secondary destinations use text/icon rows or tonal controls rather than stacks of full-width outlined pills.

Use one icon family and consistent visual sizing, with at least 48dp interactive targets. All icon-only controls need meaningful accessible names. Selected, paused, failed, and downloaded states must be understandable without color. Contrast targets are 4.5:1 for normal text and 3:1 for large text and essential control boundaries; measure the final combinations before accepting them.

## Player and persistent playback

### Composition

The player must fit essential listening controls in the usable viewport at ordinary text size on compact portrait devices. The artwork is flexible; controls and readable text take precedence.

```text
Back                 Now listening               More

                     Book cover
                     Book title
                       Author
                  Current chapter

Book progress
────────────── seekable whole-book timeline ──────────
Elapsed                                    Remaining

             Back 30s     Play/Pause     Forward 30s

        Bookmark        Chapters        Speed        Sleep
```

Center the cover and cap its portrait width at 280dp and the available width minus margins. Reduce it when height is constrained. Permit a two-line title; offer the full title through book details. On short landscape windows use artwork beside the listening controls. At large font scales allow vertical scrolling instead of clipping or reducing text size.

The timeline retains whole-book seeking and has one clearly identifiable position thumb. Endpoint markers must not look like additional current-position thumbs. Keep chapter identity close to the timeline. Use unambiguous labels such as `17h 35m left`; never show a negative duration without context. Preserve existing speed-related time semantics and label any speed-adjusted estimate explicitly.

Keep sleep timer access visible with the other listening tools; show its active countdown when set. Allow this tool row to wrap at constrained widths. Navigation away preserves playback and reveals the mini-player.

### Feedback and insets

Replace the permanently reserved player feedback surface with a shared transient feedback host. Hidden feedback occupies no layout space and renders no white panel. Visible feedback is content-sized and supports wrapping; it must not cover the timeline, playback controls, or bottom tools. Anchor it over the lower artwork area so primary controls do not move when it appears. On short or enlarged-text layouts, use an in-flow compact message adjacent to metadata while retaining access to controls through scrolling.

Preserve existing navigation Undo, bookmark Edit, busy, retry, and unavailable behavior. Announce feedback politely, respect the existing accessibility-recommended timeout, and retain failures needing action until dismissed or resolved. Keep only one transient message visible; an unresolved actionable failure takes precedence over routine success feedback. The Bookmarks screen remains an alternate route to editing after confirmation expires.

The app shell owns system-bar and mini-player space; each screen consumes its supplied content padding once. Sheets own their own navigation/keyboard clearance. Verify this ownership in the existing nested scaffolds before changing modifiers. Keyboard appearance must never move the app bar under the status bar.

The mini-player uses the shared surface palette, thumbnail, readable book title, elapsed position, and transport control. Its body opens the player; its transport button only controls playback. It remains above system navigation and reserves equivalent space in scrollable content so the final row can be reached.

## Playback and download state clarity

Book details, full player, and mini-player derive transport presentation from the same current-book playback state. A saved resume position alone must not override active playback.

| Playback state for this book | Primary action |
| --- | --- |
| No active playback and no saved progress | Play |
| No active playback and saved progress | Resume listening |
| Playing | Pause |
| Paused | Resume listening |
| Preparing/buffering | Loading… with busy indication and no duplicate start submission |
| Playback failed | Retry playback with a concise explanation |

Place transfer state in a distinct `Download` group beneath playback. A download button never uses bare `Resume`, `Pause`, or `Retry` when playback is also present.

| Download state | Presentation and actions |
| --- | --- |
| Not downloaded | Download; show total size only if known |
| Queued | Queued; Cancel download |
| Waiting for network policy | Waiting for Wi-Fi; preserve existing explicit mobile-data override and cancellation |
| Downloading | Downloading, bytes/known total, progress; Pause download; cancellation in overflow |
| Paused | Download paused, retained bytes; Resume download |
| Needs sign-in | Sign in to continue download; preserve existing recoverable state |
| Failed | Plain-language cause; Retry download and cancellation where supported |
| Verifying | Checking download; show busy state without claiming offline readiness |
| Complete | Available offline; Remove download in overflow |
| Removing | Removing download; suppress conflicting commands |

Known totals allow a determinate percentage; unknown totals use bytes and an indeterminate indicator. Never infer completion from allocated or partial bytes. The Downloads screen uses compact thumbnail rows with title, state, bytes/total, progress, and one state-appropriate primary action. Storage summary remains above the list.

Preserve whole-book verification, network policy, cancel-versus-pause behavior, and playback leases during removal. The README describes current behavior: verified downloads survive account disconnect, while incomplete remote transfers are discarded. This takes precedence over the older download spec's proposed removal of complete downloads on disconnect. This visual refinement does not alter that policy.

## Library, remote browsing, and first use

Keep the library as the home screen. Retain Add as a top-bar action. Move Settings and Downloads into a labeled overflow menu to reduce the row of unexplained icons. When connected, put a visible `Browse Audiobookshelf` entry near the library search area; remove the unlabeled cloud shortcut. Downloads also remains reachable from Settings.

Disconnected empty state: `Your next listen starts here`, supporting text describing local import or a server, a primary `Add audiobook` action opening the existing file/folder choices, and secondary `Connect Audiobookshelf` action.

Connected empty state: `Choose your first book`, primary `Browse Audiobookshelf`, and secondary `Add local audiobook`. Center the group within usable content with restrained spacing. Do not add decorative imagery purely to fill unused space.

In a populated library, order content as search, compact All/Downloaded filters, then books. Avoid a redundant heading when the screen already establishes that these are the user's books. Share artwork, title, author, and availability styling with the remote catalog.

The remote screen starts with an `Audiobookshelf` app bar, a single-line library selector with chevron, and search with search/clear controls. A one-library account can show a static library label. Do not leave an invisible dropdown affordance. Search and switching preserve the existing index/filter contracts; library switching clears the query as it does today.

Use two cover-led columns on ordinary compact widths, with consistent square artwork frames and aligned text regions. Show up to two title lines and one author line. Preserve artwork aspect ratio inside the frame and use a quiet tonal surround where needed. Fall back to one-column thumbnail rows when width or text scaling makes tiles unreadable; wider windows can add columns with a minimum tile width of 150dp.

Use the existing authenticated cover/cache path where available; remote-only items may require exposing a cover request through the existing source boundary. Missing or failed covers show a stable title/initial-based placeholder. Artwork loading never blocks metadata browsing or Add.

Before import show `Add to library`; after successful import show `Added` with a checkmark. Keep failures local to the item with Retry. Add imports metadata only and must not imply an offline download. Retain a separately labeled Download action wherever existing capabilities expose it.

Reduce routine synchronization text to supporting metadata. Loading, stale cached results, refresh failure, empty library, and no search results remain distinct. A failed refresh can leave cached results usable with a compact Retry message; no-results copy includes the query and Clear search.

## Book details

Use a centered cover above title and author on compact portrait screens. Cap artwork width at 180dp to leave room for actions and chapters. On wider windows place cover beside identity and actions. Hide absent or meaningless grouping metadata instead of reserving a line; preserve genuine collection/series names.

Display duration as readable metadata, such as `17h 35m`, with precise time available where seeking requires it. Follow identity with playback progress and the primary transport action, then the compact Download group. Place `Bookmarks` and `Listening history` in a two-column navigation row that stacks when text needs room.

Chapters follow without a wall of full-width buttons. Each row has an ordinal, readable title, duration, and current-chapter marker. Display titles with wrapping and use metadata titles ahead of filenames. Do not destructively rewrite source metadata or strip meaningful numbering; only remove file extensions in the filename fallback, falling back further to `Part N` when needed.

The final chapter must scroll fully above the mini-player. The main transport action and the mini-player must agree when they refer to the same book.

## Speed and chapter sheets

Replace the tall speed alert with a content-sized bottom sheet containing the existing supported speed values in a wrapping chip grid. Mark the current value with both a checkmark and selected semantics. Selecting a value applies it immediately and closes the sheet; retain Back, outside-tap dismissal, and an accessible close control. Preserve the existing supported values rather than introducing a new speed range.

Use a taller scrollable chapter sheet with left-aligned rows, ordinal, title, duration, and current marker. Titles wrap to reveal distinguishing words; avoid centered single-line ellipses. Open near the current chapter. Selecting a chapter uses the existing navigation/Undo contract and closes after successful navigation; show a recoverable failure without losing the selection context. The heading and close control remain outside the scrolling list. The final row remains fully reachable above system navigation.

## Settings and connection

Organize Settings into compact Playback, Audiobookshelf, Downloads & storage, Appearance, Personal records, and About groups. Use consistent section typography. Navigation rows use labels and chevrons rather than large outlined buttons. Keep destructive actions separate and explicit.

Move account entry to the existing dedicated connection screen. The disconnected Settings row says `Connect Audiobookshelf`; the connected summary shows `Connected`, a readable server host, account identity, and account actions. The complete endpoint remains inspectable in account details. Show `Browse library` as an action after successful connection.

The connection screen leads with `Connect to your audiobook server`, followed by Server address, Username, Password, and Connect. Provide persistent field labels, password visibility control, and appropriate keyboard next/done actions. Keep focused inputs and the submit action reachable with the keyboard open.

Move tunnel, LAN, Tailscale, and URL-scheme explanations into `Connection help`. Preserve the explicit acknowledgement required for HTTP, appearing only when relevant, with plain copy explaining that the connection is unencrypted. Do not weaken endpoint validation or credential handling.

Error copy maps known categories to recovery: authentication failure asks users to check credentials; unreachable server asks them to check the address and connection; certificate failure explains that a trusted secure connection could not be established. Keep sanitized technical details behind disclosure. Preserve entries for correction and re-enable retry once the request finishes. Success dismisses the keyboard and shows the connected state.

Storage copy distinguishes incomplete transfers: `79.1 MB used · 1 partial download · 0 books available offline`, when those counts are known. Do not make stored bytes sound like complete offline availability. About shows the product/version; development phase labels belong only in debug information.

Notification permission remains a system-owned dialog. Verify its trigger occurs in the relevant playback/download workflow and explain the benefit in context if needed; the screenshots alone do not establish what triggered it. Avoid repeated requests after denial and preserve existing supported behavior.

## Bookmarks, history, and saved records

Bookmark rows use the user-supplied title, or a display fallback such as `Bookmark at 0:23`; do not persist a fabricated title. Supporting text identifies chapter/part and position. Use `Play from here` only if the action actually starts playback; otherwise use `Go to position`. Keep edit accessible and put Delete in overflow, preserving existing deletion confirmation/recovery behavior. The editor supports optional text, Save/Cancel, keyboard clearance, and a visible validation/save failure state.

History retains the [recovery-first contract](2026-09-11-listening-history-recovery-first-ui-design.md): recent sessions, Before the last jump when available, explicit historical coordinates, and restore opening the player paused. Compact rows show local date/time and first/last recorded positions. Expand one session at a time; retain grouped saved positions, load-older controls, statuses, and raw-event disclosure.

Correct the earlier visual review's illustrative `3 min listened` suggestion: **do not display inferred listening duration**. Neither elapsed session time nor differences between audio positions establish listening time. Use a summary such as `Today, 11:49 AM · Intro · 0:00 → 3:06`, with full date/time available and all coordinates labeled accurately. Clear history remains secondary with its existing confirmation preserving bookmarks and current resume position.

Rename the retained-records screen `Saved records`, with explanation: `Bookmarks and listening history from books removed from your library appear here.` Empty state: `No saved records from removed books`. Inspection remains available for unavailable media; playback/restore stay disabled with an explanation until valid relinking.

Export is global today, even from an empty retained-records screen. Move its primary entry to Personal records in Settings, labeled `Export bookmarks & history`, and explain that it includes books in the library and removed books, but no audio files. Keep a secondary link from Saved records with the same scope explanation. Do not disable global export merely because the removed-book list is empty. Retain per-book export, archive import, and relinking flows without changing their data contracts.

## Implementation boundaries

Work stays primarily in `app/src/main/kotlin/com/omnitome/app/ui`:

- `theme`: central typography, shapes, and semantic surface roles.
- `navigation/OmnitomeApp.kt`: content/mini-player inset ownership and existing route wiring.
- `player`: adaptive composition, feedback host, transport presentation, sheets, and mini-player.
- `library`, `remote`, `details`, `downloads`: shared book artwork, availability, transfer presentation, and navigation affordances.
- `settings`, `connection`: account entry organization and actionable error presentation.
- `records` and `Format.kt`: readable location/date/duration formatting and record actions.

Extract only reused presentation units: book artwork/placeholder, download status group, playback action mapping, and chapter/location labels. Each takes immutable display state and event callbacks; none initiates repository mutations during composition. Existing ViewModels, PlaybackController, repositories, and download coordinator remain responsible for state and commands. Images use the existing source authorization boundary.

A UI defect shown by a screenshot must be reproduced before changing underlying state logic. Avoid treating screenshot timing or stale captures as proof of a playback-engine bug. No database migration is required by this design.

## Delivery sequence

1. **Core clarity:** shared transport mapping, distinct download wording, compact player feedback, viewport/inset fixes. Capture player and details in simultaneous playback/download states.
2. **Visual foundation and browsing:** shared theme roles and components, connected/disconnected empty states, library and remote catalog, details composition.
3. **Focused controls and setup:** speed/chapter sheets, settings organization, connection errors, keyboard behavior, download-list polish.
4. **Personal records and final consistency:** bookmark naming/actions, history presentation, saved-records/export scope, dark theme and accessibility pass.

These are implementation slices under one design, not permission to omit lower-priority findings. Each slice should preserve existing behavioral contracts and produce comparable before/after screenshots.

## Acceptance and verification

| Area | Required evidence |
| --- | --- |
| F1 player | Hidden feedback leaves no blank surface; visible success, Undo, and failure feedback do not obscure controls. Bottom tools remain reachable with system navigation and enlarged text. |
| F2 action states | While one book plays and its download is paused, details shows Pause and Resume download; mini-player agrees. Exercise the playback and transfer states independently. |
| F3 catalog | Mixed long/short titles, loaded/missing/failed covers, single/multiple libraries, search with keyboard, no results, stale results, and import failure remain readable and actionable. |
| F4 onboarding | From both disconnected and connected empty libraries, users can identify local import and the applicable server path without interpreting a cloud icon. |
| F5 details | Cover composition is intentional; playback remains dominant; supporting actions are compact; the final chapter scrolls above the mini-player. |
| F6 sheets | Every supported speed is reachable, selection is non-color-only, long chapter titles reveal distinguishing text, and the final chapter can be selected. |
| F7 setup | Empty/invalid fields, HTTP acknowledgement, authentication/network/certificate failure, retry, success, and keyboard-open states preserve readable fields and safe app-bar placement. |
| F8 consistency | App bars, sheets, mini-player, controls, and headings use the agreed roles in light and dark mode; measured contrast and accessible target sizes meet the design targets. |
| F9 records | Empty/titled/untitled bookmarks, populated/empty/interrupted history, unavailable media, removed-book records, and empty removed-book list with global export communicate accurate scope and actions. |

Capture at least compact portrait (360×640dp and 412×915dp), short landscape (640×360dp), and a wider window (800×600dp), at font scales 1.0 and 2.0. These are design verification configurations, not assumptions about the original screenshots. Include gesture and three-button system navigation, keyboard open/closed, and active/absent mini-player. At enlarged text sizes, scrolling is acceptable; clipping or inaccessible actions are not.

Use TalkBack to verify reading order, icon labels, selection, slider adjustment, feedback announcements, and focus returning to the invoking control after sheets close. Do not announce every playback tick. Verify the persistent mini-player does not duplicate full-player controls in the focus order.

For implementation, extend meaningful existing UI/state tests for playback/download labeling and inset/feedback regressions; update semantic selectors when visible labels change. Run relevant module tests, Android lint, and the existing playback journey harness with its documented device/reset requirements. Capture actual open menus/editor states and label artifacts by observed state. Use synthetic or permitted media for newly committed fixtures.

Completion requires evidence for all F1–F9 rows and no regression in local import, remote Add, verified offline playback, whole-book seeking, bookmark navigation, history restoration, or retained-record inspection. This document itself changes no application behavior.
