# Architecture · duty-notice-system

## Layers

```
┌──────────────────────────────────────────────┐
│  Vue 3 frontend (Element Plus + Pinia)        │
│  views/ pages · components/ widgets · stores/ │
└───────────────────────┬──────────────────────┘
                        │ /api/* (JWT Bearer)
┌───────────────────────▼──────────────────────┐
│  Controller layer: validation + response wrap │
└───────────────────────┬──────────────────────┘
┌───────────────────────▼──────────────────────┐
│  Service layer: business rules + authorization│
│  └─ ScopeService: HQ/DEPT/GUEST data scope    │
└───────────────────────┬──────────────────────┘
┌───────────────────────▼──────────────────────┐
│  Repository layer: Spring Data JPA            │
└───────────────────────┬──────────────────────┘
                        ▼
                   MySQL 8 (duty_db)
```

## Authorization model

Three roles bound to an organization unit:

| Role | Read scope | Write scope |
|---|---|---|
| `HQ` (center) | All units | Notices / personnel / statistics / export |
| `DEPT` (department) | Own unit only | Unit status, availability reporting, weekly plan |
| `GUEST` (visitor) | Read-only by unit | None |

**Key rule**: data-scope decisions live only in `ScopeService`. Controllers never compute
scope. A new endpoint just calls `scopeService.readOrgId(user)` (null = no restriction).

## Core data model

```
Notice
 ├─ NoticeNode (deadline nodes, 1:N)   each node highlighted independently
 ├─ NoticeRecipient (recipient units, 1:N)
 │    └─ state: UNVIEWED / VIEWED / ACCEPTED / DONE
 ├─ NoticeAnnotation (one per account, level: HQ / DEPT / TECH)
 ├─ NoticeUrge (leader urging log, repeatable, never changes state)
 └─ NoticeReminder (per-account, fired flag)

Org (tree: center → departments)
SysUser (username / role / org_id)
Person / PersonStatus / PersonExtra (staff and availability)
WeekPlan / WeekPlanItem (weekly plan)
WeekPlanTemplate / WeekPlanTemplateItem (weekday × AM/PM template, 1 per unit)
ItemRecord (free-form records, center only)
RecentItem (key-items register for inspections, per unit)
AttendPerson / AttendRecord (attendance stats, tech group)
BackupRecord / BackupMonth (backup history and month-level retention)
```

## Frontend structure

| Directory | Contents |
|---|---|
| `views/` | Pages: notices list/detail/edit, statistics, personnel, recycle bin, admin |
| `components/` | Layout, notepad, reminder watcher, personnel tables, column settings |
| `stores/` | auth (role and visibility), noticeList, notepad |
| `api/` | Endpoint wrappers + `mock.js` (fake data when no backend) |
| `utils/` | Time, date parsing, node highlighting, polling |

## Key design decisions

1. **Status is per unit**: Notice × Recipient = one status row, so "who has not confirmed"
   is a natural query.
2. **Multiple deadline nodes**: one notice can carry several deadlines, each computing
   overdue and highlight independently.
3. **Soft delete + recycle bin**: recoverable for 3 days, then cleaned by a scheduled task.
4. **Export streams through POI**: at ~20 clients it does not block request threads.
5. **Mock mode**: `VITE_USE_MOCK=true` runs the frontend with no backend at all — used for
   demos and screenshots.

## Deployment shape

Single node: MySQL 8 + `java -jar duty.jar` (embedded Tomcat) + static assets
(`npm run build` output copied to `backend/src/main/resources/static/`).
No Redis, no message queue, no external services.
