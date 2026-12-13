# Duty Notice System

> Move an organization's "notice → acknowledgement → follow-up → statistics" loop onto one web page.
> Spring Boot + Vue 3 · single-node deployment · no external services

[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE) [![CI](https://github.com/LenoLeonLeon/duty-notice-system/actions/workflows/ci.yml/badge.svg)](https://github.com/LenoLeonLeon/duty-notice-system/actions/workflows/ci.yml)
[![Java](https://img.shields.io/badge/Java-21-orange)]()
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.1.1-green)]()
[![Vue](https://img.shields.io/badge/Vue-3.5-brightgreen)]()

---

<!-- TOC -->
<details open>
<summary><b>Table of Contents</b></summary>

- [What it is](#what-it-is)
- [Features](#features)
- [Stack](#stack)
- [Quick start](#quick-start)
- [Design notes](#design-notes)
- [Known limitations](#known-limitations)

</details>
<!-- /TOC -->

## What it is

A duty-notice and follow-up tracking system for small and mid-sized organizations
(tens to hundreds of people, ~20 clients).

The usual pain: a duty officer posts a notice in a chat group, and "who read it, who
acted on it, who is late" is tracked by scrolling and asking. This system turns every
notice into a record with state, deadline, accountability, and statistics.

### Roles

| Role | Code | Scope | Can do |
|---|---|---|---|
| **Center level** | `HQ` | Whole organization | Publish notices, see all statuses, export duty diary, item records |
| **Department level** | `DEPT` | Own unit only | View/acknowledge notices sent to the unit, report personnel status, weekly plan |
| **Guest** | `GUEST` | Read-only by unit | Read only, cannot change anything |

> The default organization tree is `Center / Unit A / Unit B / Tech Group`, seeded on first start.
> All names and roles are generic — rename them in the admin panel for your own organization.

---

## Features

| Module | Description |
|---|---|
| **Notices** | Create / edit / delete, multiple deadline nodes, recipient units, auto long/short term classification, overdue highlight, keyword search, long-body folding |
| **Status tracking** | Each recipient unit has its own state (unviewed / viewed / accepted / done); HQ sees everything |
| **Annotations** | Grouped by level (center / dept / tech group); every account can read them all, one note per account |
| **Urging** | Leader accounts can urge a notice repeatedly; each urge is logged and never changes acknowledgement state |
| **Overview dashboard** | Leader landing page: completion ring, acknowledgement breakdown, per-unit bars, overdue counts |
| **Batch operations** | Batch complete, batch delete (3-day recycle bin) |
| **Duty diary** | HQ only, daily digest with Word export |
| **Weekly plan** | One entry per week, plus weekday × AM/PM templates with one-click generation |
| **Personnel status** | Departments report on-duty / leave / travel / training; HQ aggregates, with a row-number column |
| **Item records** | Notepad (rich text: bold, highlight, rule) plus a key-items register for inspections |
| **Statistics** | Duty stats, attendance stats, by unit and time |
| **Accounts** | Four role levels bound to an org unit, BCrypt password hashing |
| **Theme** | Dark / light mode toggle, remembered per browser |
| **Remembered table layout** | Column widths survive refresh / paging / re-login; the item-records notepad is drag-resizable |
| **Offline (opt-in)** | One click caches the current account's notices and personnel status for read-only viewing when the network is down; refreshes automatically when back online |
| **AI summary** (optional) | Any OpenAI-compatible endpoint; hidden when not configured |

---|---|
| **Notices** | Create / edit / delete, multiple deadline nodes, recipient units, auto long/short term classification, overdue highlight |
| **Status tracking** | Each recipient unit has its own state (unviewed / viewed / accepted / done); HQ sees everything |
| **Batch operations** | Batch complete, batch delete (3-day recycle bin) |
| **Duty diary** | HQ only, daily digest with Word export |
| **Weekly plan** | Tech group only, one entry per week, with attendance stats |
| **Personnel status** | Departments report on-duty / leave / travel / training; HQ aggregates |
| **Item records** | HQ-only 5-column free form (no / date / item / handler / note), kept long term |
| **Statistics** | Duty stats, attendance stats, by unit and time |
| **Accounts** | Three roles bound to an org unit, BCrypt password hashing |
| **AI summary** (optional) | Any OpenAI-compatible endpoint; hidden when not configured |

---

## Stack

| Layer | Choice |
|---|---|
| Backend | Spring Boot 4.1.1 · Java 21 · Spring Data JPA · MySQL 8 · Apache POI |
| Frontend | Vue 3.5 · Vite 6 · Element Plus · Pinia · Axios |
| Auth | Hand-written HMAC-SHA256 JWT (12 h expiry) |

---

## Quick start

```bash
# 1. create the database
mysql -h127.0.0.1 -uroot -p < sql/schema.sql

# 2. configure (env vars override the defaults)
export MYSQL_USER=root
export MYSQL_PASSWORD=changeme        # change this
export JWT_SECRET=$(openssl rand -hex 32)

# 3. backend
cd backend && mvn -DskipTests package && java -jar target/duty.jar

# 4. frontend
cd frontend && npm install && npm run dev
```

Default accounts created on first start (change before deploying):

| Account | Role | Unit |
|---|---|---|
| `admin` | ADMIN | — |
| `yuser` | HQ | Center |
| `l1user` | DEPT | Unit A |
| `l2user` | DEPT | Unit B |
| `juser` | DEPT | Tech Group |

---

## API overview

All endpoints are under `/api`, authenticated with a JWT bearer token, and wrapped in
`{ code, message, data }`. `code = 0` means success.

| Area | Endpoints |
|---|---|
| Auth | `POST /auth/login` · `GET /auth/me` |
| Notices | `GET/POST /notices` · `GET/PUT/DELETE /notices/{id}` · `POST /notices/{id}/accept` · `/complete` · `/unit-complete` · `/remind` · `/pin` |
| Notice nodes | `POST /notices/{id}/nodes/{nodeId}/done` · `/undo` |
| Notes | `PUT /notices/{id}/annotation` (one note per account, split by role) |
| Urging | `POST /notices/{id}/urge` (`GUEST` only, repeatable) |
| Overview | `GET /notices/dashboard` (`GUEST` only) |
| Recycle bin | `GET /notices/recycle` · `POST /notices/{id}/restore` · `POST /recycle/cleanup` |
| Items | `GET/POST /item-records` · `PUT/DELETE /item-records/{id}` |
| Key items | `GET/POST /recent-items` · `PUT/DELETE /recent-items/{id}` · `POST /recent-items/{id}/archive` |
| Weekly plan | `GET/POST /week-plans` · `PUT/DELETE /week-plans/{id}` · `POST /week-plans/{id}/apply-template` |
| Plan templates | `GET /week-plan-templates/mine` · `POST/PUT/DELETE /week-plan-templates/items[/{id}]` |
| Personnel | `GET/POST /persons` · `PUT/DELETE /persons/{id}` · `GET /persons/columns` · `POST /persons/import` |
| Attendance | `GET /person-status` · `GET /person-status/rate` · `GET /person-status/yearly` |
| Duty stats | `GET/POST /duty-stats` |
| Meeting stats | `GET /attend/records` · `GET /attend/persons` (tech group only) |
| Accounts | `GET/POST /users` · `PUT/DELETE /users/{id}` (admin only) |
| Backups | `GET /backups` · `GET /backups/status` · `GET /backups/months` · `POST /backups/manual` (admin only) |
| Export | `GET /export/tables` · `GET /export/table?name=` · `GET /export/all.zip` |

---

## Design notes

1. **Authorization lives in the service layer** — controllers only validate input; data-scope rules are centralized in `ScopeService`.
2. **Status is per unit** — one notice × each recipient unit = one status row, so "who has not confirmed" is a natural query.
3. **Multiple deadline nodes** — a notice can carry several deadlines (e.g. "submit by / inspect on"), each highlighted independently.
4. **Soft delete with recycle bin** — restorable for 3 days, auto-cleaned afterwards.
5. **Non-blocking export** — Word export streams through POI.

## Known limitations

1. Single-node only; no clustering.
2. Demo accounts are seeded on first start — **change passwords before deployment**.
3. The AI summary feature needs your own OpenAI-compatible endpoint.
4. Recycle bin auto-cleans after 3 days.

## Star History

[![Star History Chart](https://api.star-history.com/svg?repos=LenoLeonLeon/duty-notice-system&type=Date)](https://star-history.com/#LenoLeonLeon/duty-notice-system&Date)

## License

[MIT](LICENSE)
