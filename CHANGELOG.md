# Changelog

All notable changes to this project are documented here.

## v2.1.1 — 2026-12-13

Follow-up release: column widths are remembered, the notepad is resizable, and the personnel
availability table gains a row number.

### Added

- **Column widths are remembered.** Drag a column border once and the width survives refreshes,
  paging, filtering and re-login. Implemented once for every table by wrapping `el-table`
  (18 tables, zero per-page changes); widths are keyed by page + column set and stored in
  `localStorage`. The notice list keeps its own wider set of persisted widths.
- **Resizable notepad on the item-records page.** A grab handle under the editor lets you drag the
  notepad taller or shorter (140 px up to 70 % of the viewport); double-clicking it restores the
  default 210 px. The height is remembered per browser.
- **Row number column on the personnel availability table**, fixed as the first column and
  numbering 1..n in the current sort order.

### Fixed

- **Notepad was squeezed to half height on the notices page.** The rich-text editor carried its own
  `max-height: 48vh`, so inside the floating panel it rendered at half size. The editor no longer
  caps itself; the panel fills its column and the item-records page controls its own height.
- **Wrapping `el-table` hid the table methods.** Pages call `clearSelection` /
  `toggleRowSelection` / `doLayout` on the table ref, which surfaced as an "auto refresh failed"
  message in the notice list. The wrapper now forwards the inner table's methods.

---

## v2.1.0 — 2026-12-12

Feature release: dark mode, offline read-only mode, and a set of list/detail usability fixes.

### Added

- **Dark / light theme** — a toggle in the header switches the whole UI. Element Plus dark tokens
  plus a project-level override sheet; the choice is remembered per browser (`duty_theme`).
  An inline script in `index.html` applies the theme before first paint, so there is no white flash.
- **Offline read-only mode (opt-in)** — a “Make available offline” button on the notices page
  downloads the current account’s unfinished notices (with details) and the personnel availability
  data into the browser (IndexedDB) and precaches the app shell (Service Worker).
  When the network drops the UI still opens and shows that snapshot with a banner; a successful
  refresh while online updates the snapshot automatically. **Writes are not queued offline** — the
  offline mode is read-only by design.
- **Back-to-top button** — persistent at the bottom-right of every page, sitting above the floating
  “new notice” button.
- **Keyword find button** — the notice list search box now has an explicit Find button (Enter also works).
- **Inline node toggles in the list** — deadline nodes can be ticked directly from the notice list,
  not only from the detail page.
- **Rich-text notepad** — bold, three highlight colours, horizontal rule and clear-formatting.
  Both the side panel and the item-records page share the same editor and the same stored content;
  text export still yields plain text (HTML is converted on export).

### Changed

- **Annotations are now visible to every account.** The previous rule limited dept / tech-group
  annotations to the owning unit; all annotations are now shown to everyone. Urging records keep
  their original visibility rule.
- **Notice overview dashboard** — all ring/pie charts consolidated into one card
  (completion, acknowledgement-status breakdown, long-term vs short-term), plus extra indicators
  (participating units, task count, average unit completion) and a redesigned layout.
- **Backup & cleanup** — the separate “purge old notices” card was merged into the backup card as a
  compact danger strip; the full deletion rules moved into a hover tooltip.
- **Long content folding** — on the detail page and in the notice list (“detailed” view) long bodies
  collapse to half a screen with an expand/collapse control and in-box scrolling.
  The list uses a different threshold from the detail page because its content column is much narrower.
- **Item records page** — the free-form table was replaced by the key-items register; the page is now
  notepad + key items.
- Leader (`GUEST`) accounts land on the notice overview dashboard after sign-in, and every module
  shows only data for their own level (HQ sees all units, dept / tech group see their own).

### Fixed

- **Service Worker could pin an old build.** The shell cache used cache-first for static assets, so a
  newly deployed version was never picked up. It now uses network-first with cache fallback and a
  versioned cache name, so deploying a new build takes effect after a normal reload.

---

## v2.0.0 — 2026-12-07

Major release. Adds leader annotations, urging, an overview dashboard, weekly-plan templates and a
key-items register; reworks the personnel tables.

### Added

- **Notes (replaces the old separate "remark" and "approval" features)**
  Grouped by level (Center / Dept / Tech Group). Center-level notes are visible to everyone;
  dept and tech-group notes are visible only inside the owning unit. One note per account —
  writing again overwrites your own. A non-empty write resets the recipients' acknowledgement state,
  because the content changed and must be re-confirmed.
- **Leader annotation** — `GUEST` accounts get a "Note" action on every row; the dialog shows the
  notice read-only on the left and the notes panel on the right.
- **Urging** — `GUEST` accounts can urge a notice from the list. Repeatable, each urge is logged
  separately, and it **never changes acknowledgement state**. The notice detail page shows the urge
  log read-only (center-level urges are visible to everyone, dept-level only within the unit).
- **Overview dashboard** — `GUEST`-only board rendered with plain SVG: completion-rate ring,
  per-unit completion bars and overdue counts.
- **Weekly-plan templates** — one template per unit keyed by weekday × AM/PM. "Generate from
  template" applies it to a chosen week, mapping weekdays to real dates and skipping any slot whose
  content already exists, so clicking twice never duplicates rows.
- **Key items** — a per-unit register of the items you need to be able to answer for during an
  inspection. Carries key talking points and a three-state progress field (not started / in progress
  / done), plus manual archiving. Unavailable to `ADMIN`; `GUEST` is read-only.
- **Personnel tables** — the name column is frozen at the left; the left/right scroll arrows stay
  pinned to the viewport centre instead of scrolling away; column visibility, drag-resize, export
  and import-and-update.
- **Backups** — hourly rolling snapshot, daily and monthly archives, retention by month, manual
  backup, and automatic quiet hours (01:00–07:00).

### Changed

- Role values are now `ADMIN` / `HQ` / `DEPT` / `GUEST`.
- The notice list action column shows `Detail / Note / Urge` depending on role.
- The meeting-statistics page was retired; the tech group keeps only the meeting-task statistics table.

### Fixed

- Missing request parameters and unsupported methods now return 400/405 instead of 500.

---

## v1.0.0

First public release: notice publishing and acknowledgement, item records, duty statistics,
personnel and attendance, weekly plan, recycle bin, exports.
