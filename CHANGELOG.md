# Changelog

## [1.0.0] - 2026-12-02

Initial public release (anonymized from an internal deployment).

### Features
- Notice lifecycle: create / multi-node deadlines / per-unit status / overdue highlight
- Three-tier roles: HQ (center-level), DEPT (department-level), GUEST (read-only visitor)
- Batch completion and soft delete with 3-day recycle bin
- Duty diary export (Word) for HQ
- Weekly work plan and attendance stats for the tech group
- Personnel status reporting and aggregation
- Item records (5-column free table, HQ only)
- Optional AI summary via any OpenAI-compatible endpoint
- JWT (HMAC-SHA256) auth, BCrypt password hashing
