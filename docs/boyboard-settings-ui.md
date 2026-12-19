# Boyboard settings UI — owned component layer (soft fork)

**Status:** Decision (2026-12-19), implemented: shared component layer
(`uix/settings/boyboard/BoyboardComponents.kt`); the pilot (voice-input sub-pages) is repointed and
accepted by the maintainer ("this looks good"); the main voice page (`pages/VoiceInput.kt`) is
repointed with icons kept on every row. The maintainer then exempted the main settings page
("the main settings page is fine how it is") and asked for **all sub-pages** to be converted.
Three waves are done (voice pages + PredictiveText; then Swipe / WordBlacklist / Help / Misc /
Search / Actions / Credits / AddLanguage; then `Typing.kt` — the big one); a fourth batch added `AdvancedParameters.kt`,
`modelmanager/` (`ModelList.kt` + `ModelManage.kt`) and `pdict/PersonalDictionary.kt`; remaining:
`Languages.kt`, `Payment.kt`, `DevSettings.kt`, themes, dev/editor screens — see "Rollout".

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

## Icon handling (added during expansion, 2026-12-19)

Maintainer constraint: **keep icons where possible; just reduce the spacing around them** —
compaction must not strip icons.

- **Alignment rule.** FUTO keeps every row's text at the same x by always rendering the 48 dp icon
  column. Boyboard does the same more cheaply: on a page where any row carries an icon, **every row
  on that page carries one** — text starts at 16 + 32 + 12 = 60 dp everywhere (vs FUTO's 80 dp),
  with no ragged indent and no dead space. Pages with no icons at all (the voice sub-pages) keep
  icon-less rows at 16 dp.
- **Icon slot + tint.** `BoyboardRow`'s optional icon renders in a 32 dp column followed by a 12 dp
  spacer. `BoyboardRowIcon(res)` is the standard way to pass one: it tints at content color 75%
  alpha (FUTO's `NavigationItem` Misc convention) and sets no content description — the row title
  carries the meaning for accessibility and search.
- **Nav rows** keep FUTO's trailing `ArrowForward` (the `NavigationItemStyle.Misc` look) as trailing
  content, and navigate via `LocalNavController.current.navigate(navPath)` — the same mechanism
  `userSettingNavigationItem` used.
- **Icon sources, in preference order:** (1) FUTO drawables that fit (`mic_fill` — speech engine;
  `icon_spellcheck` — text cleanup); (2) hand-drawn boyboard-owned line-art vectors matching FUTO's
  style (24 dp, ~1.6 stroke, white, round caps/joins, tinted at draw time): `boyboard_swap`
  (backend picker), `boyboard_sound` (indication sounds), `boyboard_sparkle` (bubble animation),
  `boyboard_stop` (end of speech); (3) core Material icons only — the app depends on
  `material-icons-core`, not `-extended`; adding the extended dependency was rejected (APK bloat +
  a new build-file divergence). New drawables get the `boyboard_` prefix so ownership is visible
  in git.
- **FUTO controls stay FUTO's.** The backend row reuses FUTO's `DropDownPicker` composable inside
  the Boyboard row shell; switches and sliders are plain Material controls rendered by the Boyboard
  layer. Only row shells are Boyboard's; FUTO component files are never forked.
- **Radio rows: button trailing.** FUTO's `SettingRadio` puts the radio button in the leading icon
  column (44 dp indent). Boyboard's `BoyboardRadioGroup` puts it **trailing**, so option text starts
  at the same 16 dp as every other row; FUTO's `hints` (key-layout previews, used by the number-row
  style setting) render beside the radio. Radio semantics are unchanged.

## What this means for merges — runbook for the agent doing the update

boyboard is currently **0 behind / 32 ahead** of `origin/master` (merge-base `0e47cdaf7`, 2026-12-13;
re-check at merge time). FUTO files boyboard has already diverged on: `SettingsActivity.kt`,
`SettingsNavigator.kt`, `uix/actions/VoiceInputAction.kt`, `credits/ThirdPartyList.kt`, and the
converted pages `pages/VoiceInput.kt`, `pages/PredictiveText.kt`, `pages/Swipe.kt`,
`pages/WordBlacklist.kt`, `pages/Help.kt`, `pages/Misc.kt`, `pages/Search.kt`, `pages/Actions.kt`,
`pages/Credits.kt`, `pages/AddLanguage.kt`, `pages/Typing.kt`, `pages/AdvancedParameters.kt`,
`pages/modelmanager/ModelList.kt`, `pages/modelmanager/ModelManage.kt`,
`pages/pdict/PersonalDictionary.kt`. (`pages/Languages.kt` was already diverged before the sweep.) `Components.kt` is **not** among them — and must stay that way.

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
   `BoyboardLingerSlider`) are gone. Maintainer feel test: **accepted** ("this looks good"), with the
   constraint that icons be kept where possible.
3. **Done (2026-12-19):** expansion step 1 — `pages/VoiceInput.kt` repointed: the backend dropdown
   row (FUTO's `DropDownPicker` control inside a Boyboard shell), the two toggles
   (`BoyboardToggleRow` + `useDataStore` binding), and the three nav rows (`BoyboardRow` +
   `LocalNavController` navigation + trailing arrow). Every row carries an icon (see "Icon
   handling"); four new `boyboard_*.xml` drawables join the two reused FUTO ones.
4. **Done (2026-12-19):** component layer extended for the sub-page sweep — `BoyboardRadioGroup`
   (FUTO `SettingRadio`: radio-button rows under a `ScreenTitle`, with FUTO's `hints`/`subcontent`
   slots) and the slider family `BoyboardSettingSliderRow` + `BoyboardSettingSlider` /
   `BoyboardSettingSliderSharedPrefsInt` wrappers (faithful port of FUTO's
   `SettingSliderForDataStoreItem`: power curve, hard range, live save, tap-the-value number field).
   Two new drawables: `boyboard_transformer`, `boyboard_keytap`.
5. **Done (2026-12-19):** `pages/PredictiveText.kt` converted — first page of the sub-page sweep.
   Design decision recorded here: FUTO draws sub-page nav rows with `NavigationItemStyle.Home*`
   (coloured circle icon, no arrow); Boyboard renders **sub-page nav rows like the voice page** —
   plain tinted icon + trailing arrow — for a consistent fork look. The coloured circles stay on the
   main page, which is exempt.
6. **Done (2026-12-19):** second wave of the sub-page sweep — `Swipe.kt` (toggles, KASROZ +
   shortcuts nav rows, suggestion-mode radio group with preview subcontent, legacy-swipe toggle),
   `WordBlacklist.kt` (both toggles keep the legacy-default pref chain; blacklisted-word rows),
   `Help.kt` (version rows keep the clipboard + developer easter-egg logic verbatim; six openURI
   rows), `Misc.kt` (export/import rows), `Search.kt` (the "option exists but disabled" fallback
   row — search results render through the converted pages automatically), `Actions.kt` (the two
   quick-option toggles keep FUTO's action-map bookkeeping; `SettingToggleRaw(enabled, …)` maps to
   `BoyboardToggleRow(checked = enabled, enabled = !disabled)`; per-action editor rows keep their
   category icons), `Credits.kt` (contribution rows + project-info URL row; the custom category
   cards stay), `AddLanguage.kt` (language list rows; layout-preview screen stays). `KASROZMenu`
   and the action/theme editors stay FUTO-rendered (demo/editor screens, not row lists).
7. **Done (2026-12-19):** `pages/Typing.kt` converted — the big one (hosts the keyboard / typing /
   number-row / long-press / resize menus). Every `userSetting*` shell is kept (search index +
   visibility) and only the row composable swapped: toggles → `BoyboardToggleRow` (shared-prefs and
   data-store bindings), the dropdown rows → `BoyboardRow` + FUTO `DropDownPicker`, the number-row
   style radio → `BoyboardRadioGroup`, the sliders → `BoyboardSettingSlider` /
   `BoyboardSettingSliderSharedPrefsInt` (section-style faithful ports — all their audio / ringer /
   sync machinery kept verbatim). Design decisions recorded here: (a) the `PrimarySettingToggle`
   **pill stays** — it is a hero control, not a row, a deliberate exception; (b) the number-row
   **split behaviour is reproduced** — tapping the row opens the number-row submenu, tapping the
   trailing `Switch` toggles the setting (the number row is only reachable via that submenu, so the
   affordance must stay; no divider); (c) nav rows keep the trailing `ArrowForward`. Icons follow the
   all-icons rule: two new drawables (`boyboard_vibrate`, `boyboard_autofill`) plus reused FUTO ones
   (`maximize`, `direction_arrows`, `arrow_up`, `more_horizontal`, `keyboard`, `smile`, `delete`,
   `undo`, `eye`); FUTO's existing text-mark icons (`123`, `Aa`, `.`) are kept as-is. Pending after
   this: `Languages.kt`, the `pdict/` and `modelmanager/` lists, `DevSettings.kt`, themes screens.
   `Home.kt` is **exempt** (maintainer: the main page is fine). Custom editor/preview screens
   (resize preview, long-press layout editor, theme editor, …) are not row lists — evaluate case by
   case; they likely stay FUTO-rendered unless the maintainer wants them touched.
8. **Done (2026-12-19):** fourth batch — `AdvancedParameters.kt` (the two power sliders →
   `BoyboardSettingSlider`), `modelmanager/` (`ModelNavigationItem` keeps FUTO's `cpu` icon on a
   `BoyboardRow`; the damaged-model, set-default, export / finetune / delete rows become icon-less
   `BoyboardRow`s + trailing arrow — that page has no icons to keep; `isPrimary` is retained for call
   compatibility but no longer draws a colour), and `pdict/PersonalDictionary.kt` (import / add-word
   rows keep the `plus_circle` icon, file rows keep `file_text`; word and language rows are icon-less
   `BoyboardRow`s + arrow). Design note: pdict's Words section mixes an icon-carrying Add-word action
   row with icon-less word rows, so text x differs within that one section — recorded here in case the
   maintainer later wants content rows to carry icons too. Remaining after this: `Languages.kt`,
   `Payment.kt`, `DevSettings.kt`, themes, dev/editor screens.
9. This document plus the runbook is the maintenance contract. Update it whenever the design or the
   merge process changes.