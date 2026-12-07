# Changelog

All notable changes to this project are documented here.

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
