# Boyboard settings UI — owned component layer (soft fork)

**Status:** Decision (2026-12-19), implemented for the pilot: shared component layer
(`uix/settings/boyboard/BoyboardComponents.kt`) + voice-input pages repointed. Expansion to the other
settings pages is pending the maintainer's feel test.

**Audience:** the agent (or agents) maintaining this fork. The human maintainer deliberately does not
read or write this Android UI code; every change here is agent work, and this document is the contract
that lets any agent — this one or a more capable successor — continue it without re-deriving the reasoning.

## Why this fork exists

FUTO's settings row (`SettingItem`, `java/src/org/futo/inputmethod/latin/uix/settings/Components.kt`
~line 205) reserves a fixed leading gutter — a 48 dp icon column plus 4 dp / 16 dp / 12 dp spacers, so
**80 dp before the first letter of text** — even when no icon is passed (the 48 dp column renders
unconditionally; only its contents are optional). Rows have a 68 dp minimum height (48 dp when
`compact`). On a ~412 dp-wide phone that is ~19% of the width spent on dead space for every icon-less
row, which is why the settings read as indented and sparse.

Two more facts that shape the decision:

- Boyboard's slider rows (Pause length, Keep model after dictation) already bypass `SettingItem` with
  hand-rolled 16 dp padding, so they do not line up with the toggles above and below them.
- FUTO's contribution policy bars AI-authored changes, so nothing written here can be upstreamed. The
  divergence has to live in boyboard-owned files, and there is no "give it back" path.

## Decision

**Boyboard owns a settings row component layer and points the settings pages at it. FUTO's component
files are not forked.**

1. **A shared Boyboard component layer** — a new file (e.g.
   `java/src/org/futo/inputmethod/latin/uix/settings/boyboard/BoyboardComponents.kt`) holding compact
   row composables. Boyboard row composables already exist scattered per-page as `private`
   (`BoyboardSettingRow`, `BoyboardSwitchRow`, `BoyboardPauseSlider`, `BoyboardLingerRow`, …); this
   consolidates them into one shared layer with a consistent spec:
   - title + optional subtitle/description + trailing control (toggle / slider / chevron);
   - **no icon gutter** unless an icon is explicitly passed (then a modest 24–40 dp column);
   - 16 dp leading/trailing padding, aligned with the existing sliders;
   - minimum height ~48–56 dp (down from FUTO's 68 dp).
2. **Do not fork FUTO's component files** (`Components.kt`, `UserSettingsMenu.kt`, …). Leave them
   untouched so upstream changes to them merge cleanly. If upstream adds a component boyboard needs,
   prefer wrapping it, not copying it.
3. **Point the pages at the Boyboard components.** Voice-input pages first as a pilot
   (`BoyboardSttEngines`, `BoyboardSpeechSettings`, `BoyboardCleanupMenu`, `BoyboardEndOfSpeechMenu`),
   then FUTO's pages as desired.
4. **Keep Boyboard component signatures close to the FUTO components they replace**
   (title / subtitle / onClick / icon? / content) so upstream diffs re-express mechanically.
5. **FUTO's navigation shell stays.** `UserSettingsMenu` routing and `SettingsNavigator` keep working;
   only row-level presentation is replaced. Forking the nav shell is a bigger job and is not needed to
   fix the wasted space.

## What this means for merges — runbook for the agent doing the update

boyboard is currently **0 behind / 25 ahead** of `origin/master` (merge-base `0e47cdaf7`, 2026-12-13).
FUTO files boyboard has already diverged on: `SettingsActivity.kt`, `SettingsNavigator.kt`,
`pages/VoiceInput.kt` (~110 lines), `uix/actions/VoiceInputAction.kt`, `pages/Languages.kt`,
`pages/Credits.kt`, `credits/ThirdPartyList.kt`. `Components.kt` is **not** among them — and must stay that way.

When merging `origin/master`:

1. **Conflicts concentrate in the repointed page files** (plus the already-diverged files above). Those
   are boyboard-owned, and the design is understood here.
2. **`Components.kt` and other FUTO component files merge cleanly** — boyboard does not touch them.
   Never fork one during a merge. If a conflict appears in one of these files, something has gone wrong.
3. **Resolving a page conflict** = take upstream's change and re-express it with the Boyboard components:
   a new `SettingItem(...)` row becomes `BoyboardSettingRow(...)`. Keep upstream's text, values and
   behavior; change only the presentation wrapper.
4. **New FUTO settings pages** merge cleanly but may not be routed in boyboard's `SettingsActivity` /
   `SettingsNavigator` — check and route them, or record them as missing.
5. **After the merge:** compile (`:compileUnstableDebugKotlin`), run `stt-core` tests if they were
   touched, build the unstable-debug APK, install, and eyeball the settings screens.

## Accepted costs (why this is not free)

- **A standing re-expression job.** Every upstream settings-UI change on a repointed page must be
  ported into the Boyboard components by an agent. Bounded — FUTO's settings UI changes a few times a
  year — but permanent.
- **"Tiny changes" is not guaranteed.** Repointing a page means diverging on many lines of it. Small
  upstream tweaks are small conflicts; a structural rework of a page means re-laying the whole page in
  the Boyboard design.
- **Porting is visible, not silent** — the win over forking `Components.kt`. When upstream adds a row to
  a repointed page, git flags a conflict, so the agent sees the work. With a forked component layer, new
  options would silently never appear.
- **Trade against pure-additive:** repointing FUTO's pages means boyboard no longer auto-inherits FUTO's
  page updates; the Boyboard look is maintained by hand.

## Rollout

1. **Done (2026-12-19):** shared component layer — `BoyboardRow`, `BoyboardToggleRow`,
   `BoyboardSliderRow` in `uix/settings/boyboard/BoyboardComponents.kt`.
2. **Done (2026-12-19):** pilot — `BoyboardSpeechSettings.kt` and `BoyboardSttEngines.kt` repointed;
   the private per-page duplicates (`BoyboardSettingRow`, `BoyboardSwitchRow`, `BoyboardPauseSlider`,
   `BoyboardLingerSlider`) are gone. Awaiting the maintainer's feel test on the installed build.
3. Pending: expand to FUTO's pages (starting with `VoiceInput.kt`, whose icon-less nav rows carry the
   same 80 dp gutter) as desired.
4. This document plus the runbook is the maintenance contract. Update it whenever the design or the
   merge process changes.