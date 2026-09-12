# Listening history recovery UI Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task.

**Goal:** Implement the approved listening-history redesign so users can review the position before a jump and browse earlier saved positions without duplicating normal Play/resume.

**Architecture:** Add pure recovery and timeline projection helpers in the app layer. Extend the records repository with bounded newest-navigation, session-summary, and descending event reads. Keep `HistoryViewModel` as the request-generation owner and render the shortcut, session browser, grouped timeline, and explicit position preview in Compose. Existing playback restore and `PositionResolver` remain authoritative.

**Tech Stack:** Kotlin, coroutines/StateFlow, Jetpack Compose Material 3, Room, JUnit.

## Global Constraints

- Normal continuation uses the player's Play action; History does not feature an equivalent latest-position restore.
- Every restore is explicit, opens the player paused, and uses existing position validation.
- Requested seek destinations are descriptive only; only completed actual destinations are restore endpoints.
- No persistence columns, recording semantics, archive formats, bookmark semantics, or playback-service changes.
- History reads are bounded, paginated, generation-scoped, and off the UI thread.
- Grouping is presentation-only; every persisted event remains addressable by stable ID and sequence.

---

### Task 1: Add pure recovery and timeline projections

**Files:**
- Modify: `app/src/main/kotlin/com/omnitome/app/ui/records/HistoryUiLogic.kt`
- Test: `app/src/test/kotlin/com/omnitome/app/ui/records/HistoryUiLogicTest.kt`

**Interfaces:**
- `historyCandidate(event: HistoryEvent): HistoryCandidate?` returns endpoint, position, and label according to the approved event/status table.
- `groupHistoryEvents(events: List<HistoryEvent>, hasOlderPage: Boolean): List<HistoryTimelineItem>` emits stable grouped or raw-addressable items.

- [ ] Write tests for completed seek destination, pending/failed seek origin, requested-never-selected, lifecycle fallback, exact pause/resume grouping, checkpoint grouping limits, explicit boundary events, stable keys, and partial-page continuation labels.
- [ ] Run `./gradlew :app:testDebugUnitTest --tests 'com.omnitome.app.ui.records.HistoryUiLogicTest' --console=plain` and verify the new tests fail because the projections do not exist.
- [ ] Implement the immutable candidate/item types and pure projection functions. Use record/layout/part/offset/nullable-whole-book equality; reject cross-record positions; preserve constituent event IDs and sequences in groups.
- [ ] Run the focused test command again and verify it passes.
- [ ] Commit `feat: add history recovery projections`.

### Task 2: Add bounded Room repository reads

**Files:**
- Modify: `core/model/src/main/kotlin/com/omnitome/model/records/RecordsRepository.kt`
- Modify: `data/local/src/main/kotlin/com/omnitome/data/local/db/RecordsDao.kt`
- Modify: `data/local/src/main/kotlin/com/omnitome/data/local/records/RoomRecordsRepository.kt`
- Test: `data/local/src/test/kotlin/com/omnitome/data/local/records/HistoryReadsTest.kt`

**Interfaces:**
- `suspend fun latestNavigation(recordBookId: String): HistoryEvent?` returns newest SEEK/RECOVERY by session ordinal then sequence.
- `suspend fun sessionSummaryEvents(sessionIds: List<String>): Map<String, List<HistoryEvent>>` returns bounded first/newest candidate events for each supplied session.
- `suspend fun eventsBefore(sessionId: String, beforeSequence: Long?, limit: Int): List<HistoryEvent>` returns descending pages.
- `suspend fun eventAtOrBefore(sessionId: String, atMs: Long): HistoryEvent?` returns the timestamp-located candidate with sequence tie-break.

- [ ] Add Room DAO queries joining sessions so record ownership and session ordinal are enforced. Use `ORDER BY sessionOrdinal DESC, sequence DESC`, bounded limits, and an index only if query-plan verification demonstrates it is needed.
- [ ] Add repository mapping and input validation (`limit > 0`, nonnegative sequence/timestamp cursor where applicable).
- [ ] Write tests for navigation beyond 50 events, session summary independent of loaded pages, descending cursor boundaries without duplicates, timestamp ties, no candidate, and record isolation.
- [ ] Run `./gradlew :data:local:testDebugUnitTest --tests '*HistoryReadsTest' --console=plain` and verify it passes.
- [ ] Commit `feat: add bounded history reads`.

### Task 3: Extend ViewModel state and request generations

**Files:**
- Modify: `app/src/main/kotlin/com/omnitome/app/ui/records/HistoryViewModel.kt`
- Modify: `app/src/test/kotlin/com/omnitome/app/ui/records/HistoryViewModelTest.kt`

**Interfaces:**
- `HistoryUiState` gains `latestNavigation`, per-session summaries, `isLoadingNavigation`, `navigationError`, descending event cursors, `timeLookup`, and per-request errors/loading.
- `loadEvents(sessionId: String)` starts newest-first paging; `loadOlderEvents(sessionId: String)` continues it.
- `findRecordedTime(sessionId: String, atMs: Long)` locates an event and anchors that session's event view.
- `backToNewest(sessionId: String)` resets the anchored view.

- [ ] Add fake-repository tests for independent navigation/session loading, stale refresh responses, same-ID finalization replacement, one-expanded-session behavior, descending pagination, time lookup anchoring, retry at the same cursor, clear invalidation, and duplicate restore prevention.
- [ ] Run the focused ViewModel tests before implementation and verify the new cases fail.
- [ ] Implement state and request identity tracking without replacing full-session summaries from partial event pages. Use `Dispatchers.IO` for repository work through the existing scope context and retain immutable state publication.
- [ ] Update `summarize` to consume repository-provided summary events; preserve existing restore/bookmark validation and clear generation behavior.
- [ ] Run `./gradlew :app:testDebugUnitTest --tests '*HistoryViewModelTest' --console=plain` and verify all existing/new tests pass.
- [ ] Commit `feat: page history from newest events`.

### Task 4: Render the redesigned History screen

**Files:**
- Modify: `app/src/main/kotlin/com/omnitome/app/ui/records/HistoryScreen.kt`
- Modify: `app/src/main/kotlin/com/omnitome/app/ui/records/HistoryUiLogic.kt`
- Modify: `app/src/test/kotlin/com/omnitome/app/ui/records/HistoryRecoveryTest.kt`

**Interfaces:** Consume the ViewModel state and projection types from Tasks 1–3; keep `RestorePositionSheet` explicit and reusable.

- [ ] Replace the latest-position hero with a compact `Before the last jump`/`Before the last restore` review shortcut that opens a preview and never restores on row contact.
- [ ] Render `Recent sessions` rows with start/last context, status labels, newest-first expansion, `Find a recorded time`, `Load older events`, grouped/raw toggle, and explicit endpoint selection. Show checkpoint ranges without losing individual event selection.
- [ ] Keep retained/unavailable explanations adjacent to disabled actions; use one scrolling surface consuming insets once; preserve large-text wrapping, dark contrast, stable semantics, and disclosure focus.
- [ ] Add Compose tests for shortcut-before-expansion, normal browsing without navigation, explicit restore/bookmark action, insets, unavailable controls, group/raw toggles, and no automatic restore.
- [ ] Run `./gradlew :app:testDebugUnitTest --tests '*HistoryRecoveryTest' --console=plain` and compile the app.
- [ ] Commit `feat: redesign history recovery browsing`.

### Task 5: Integrated verification

**Files:**
- Modify: `docs/superpowers/plans/2026-09-11-listening-history-recovery-ui.md`
- No production changes unless verification exposes a defect.

- [ ] Run `./gradlew :app:testDebugUnitTest :data:local:testDebugUnitTest --console=plain` and `git diff --check`.
- [ ] Review the spec against the implementation: no latest-position hero, no duration estimate, no requested-target restore, independent reads, bounded pagination, and preserved raw events.
- [ ] If a connected Pixel is available, verify shortcut, earlier-position browsing, time lookup, unavailable state, large text, dark theme, TalkBack semantics, and bottom navigation-bar clearance. Record unavailable device gates accurately.
- [ ] Commit `docs: verify history recovery implementation` only if verification requires documentation updates.
