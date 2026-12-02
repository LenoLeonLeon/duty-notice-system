# Contributing

Thanks for helping improve this project.

## Ground rules

1. **No plaintext secrets.** Database passwords and JWT secrets are injected through
   environment variables (`MYSQL_PASSWORD`, `JWT_SECRET`). CI scans for them.
2. **Keep authorization in the service layer.** Data-scope rules belong in
   `ScopeService`, not scattered across controllers.
3. **Keep the naming generic.** This is a de-identified open-source edition:
   roles are `HQ` / `DEPT` / `GUEST`; organizations are `Center` / `Unit A` / `Unit B` /
   `Tech Group`. Do not reintroduce organization-specific vocabulary.
4. **Database changes** must stay compatible with `ddl-auto=update` and existing seeds.

## Development setup

```bash
# backend
cd backend && mvn -DskipTests package

# frontend (mock mode works without a backend)
cd frontend && npm install && VITE_USE_MOCK=true npm run dev
```

## Pull request checklist

- [ ] `mvn -DskipTests package` passes
- [ ] `npm run build` passes
- [ ] no plaintext credentials
- [ ] README updated if behaviour changed
