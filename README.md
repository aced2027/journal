# TradeNotBook — Meridian Desk (Java Edition)

Trading journal web application — **Java / Spring Boot** port of the original
Next.js full-stack project (TradeNotBook-main). One runnable jar serves the
REST API **and** the React SPA on a single origin, backed by an embedded
SQLite file database.

```
┌────────────────────────────────────────────────────────────┐
│  Spring Boot (meridian-desk-1.0.0.jar)                     │
│                                                            │
│  /            React SPA (static export, embedded)          │
│  /api/*       REST controllers (20 endpoints)              │
│  │                                                        │
│  ├─ layers/   API guard: rate limit, metrics, logs, cache, │
│  │            backups, AI usage                            │
│  ├─ svc/      business logic (trades, import, AI report,  │
│  │            news, FX, seeding)                           │
│  └─ JPA/Hibernate over SQLite (db/tradenotbook.db)         │
└────────────────────────────────────────────────────────────┘
```

## Tech stack mapping (what changed and why)

| Concern | Before (Next.js) | After (Java) |
| --- | --- | --- |
| Runtime | Node / bun + Next.js 16 | **Java 21 + Spring Boot 3.5** |
| Build | `npm run build` | **Maven** (`./mvnw package`) |
| HTTP API | 20 Next.js route handlers in `src/app/api/**` | **Spring MVC `@RestController`s** in `api/` |
| ORM | Prisma (schema-first) | **Spring Data JPA / Hibernate** (entities in `domain/`) |
| Database | SQLite file (`db/`) | **SQLite file** (xerial `sqlite-jdbc` + Hibernate community dialect) — same engine, WAL mode, `VACUUM INTO` backups preserved |
| Validation | zod schemas | explicit validation in services (`ApiException` → `{"error": …}` with 400/404/409) |
| Middleware (security headers, request id) | `src/middleware.ts` | `config/SecurityHeadersFilter` (servlet filter) |
| API guard (`withApi`: rate limit / metrics / access logs) | `src/lib/layers/with-api.ts` | `layers/ApiGuardFilter` + `RateLimiter`, `Metrics`, `Logs` |
| AI provider | `z-ai-web-dev-sdk` (GLM-4.6v / GLM-4.6) | OpenAI-compatible HTTP client (`svc/TradeAiService`), endpoint/model configurable — graceful degradation preserved |
| Rate limiting | token bucket, in memory | identical token-bucket port (`layers/RateLimiter`) |
| Caching / AI usage / backups | `lib/layers/cache.ts` / `usage.ts` / `backup.ts` | `layers/TtlCache`, `layers/UsageService`, `layers/BackupService` |
| Database seed | `prisma/seed.ts` | `svc/WorkspaceSeeder` (runs automatically on an empty DB; deterministic mulberry32 RNG) |
| Frontend | Next.js dev server on :3000 + API on same server | same React code, built once as a **static SPA** (`frontend/`) and embedded in the jar at `src/main/resources/static` — no Node in production |

Everything else — the whole React UI (dashboard, trades, notebook, reports,
calculator, strategies, news, system console), all client-side analytics and
filtering — is unchanged TypeScript/React, built with `npm run build` inside
`frontend/` only when the UI changes.

## Run it

```bash
# production (jar already contains the built UI)
java -jar target/tradenotbook.jar
# → http://localhost:8080   (UI + API + seeded demo workspace)

# development: backend from IDE / mvn spring-boot:run, then
cd frontend && npm install && npm run dev
# → http://localhost:3000 (CORS-enabled against :8080)
```

Build from scratch:

```bash
mvn package          # compiles, tests, produces target/tradenotbook.jar
```

Rebuild the frontend bundle after changing UI code:

```bash
bash scripts/sync-frontend.sh   # npm build → copies out/ into resources/static
mvn package
```

## Configuration (application.properties)

| Key | Default | Purpose |
| --- | --- | --- |
| `spring.datasource.url` | `jdbc:sqlite:db/tradenotbook.db?journal_mode=WAL…` | SQLite file location |
| `app.seed-on-empty` | `true` | seed the demo workspace when the DB starts empty |
| `ai.base-url` | `https://api.z.ai/api/paas/v4` | any OpenAI-compatible chat-completions endpoint |
| `ai.api-key` (env `ZAI_API_KEY`) | *(empty)* | empty ⇒ AI reports degrade gracefully (cache/stale/502), everything else keeps working |
| `ai.model-vision` / `ai.model-text` | `glm-4.6v` / `glm-4.6` | models for the trade report |
| `server.port` | `8080` | HTTP port |

## Project layout

```
src/main/java/com/tradenotbook/meridian/
├── MeridianApplication.java      entry point
├── api/        17 REST controllers (ports of the 20 Next.js route handlers)
├── config/     security headers filter, CORS, error masking
├── domain/     15 JPA entities (ports of the Prisma models)
├── layers/     the "13 layers" production framework port:
│               ApiGuardFilter, RateLimiter, Metrics, Logs, TtlCache,
│               UsageService, BackupService
├── repo/       Spring Data repositories
├── svc/        business logic: TradeService, ImportService (FIFO/LIFO fill
│               matching), NewsService (newsdata.io → Google News RSS
│               fallback + image proxy), FxRatesService, TradeAiService,
│               Instruments, Serializers, WorkspaceSeeder
└── support/    Json / Ids helpers

frontend/                         the React SPA (Next.js static export)
src/main/resources/static/        the built SPA bundle served by Spring
scripts/sync-frontend.sh          rebuild the SPA into the jar
```

## API surface (unchanged from the original)

Bootstrap `GET /api/bootstrap`; trades `GET/POST/DELETE /api/trades`,
`POST /api/trades/bulk`; accounts `GET/POST/PATCH/DELETE /api/accounts`;
playbooks `GET/POST/DELETE /api/playbooks`; tags / folders / notes CRUD;
`POST /api/rule-checks`; `PUT /api/settings`; `GET /api/day-view?tz=`;
`POST/DELETE /api/import` (CSV round-trip + raw-fills with FIFO/LIFO);
`GET /api/export` (review bundle download); `GET /api/fx-rates`;
`GET /api/news` (+ `?fresh=1`, `?img=…` image proxy); `GET /api/health`;
system ops `GET /api/system/metrics|logs|backups`, `POST /api/system/backups`;
`POST /api/reports/trade-ai`.

All JSON contracts (field names, ISO-8601 timestamps, nested trade
relations) are byte-compatible with the original API — the React client
needed **zero changes** to its `src/lib/meridian/api.ts` fetch layer.

## Not ported (Next.js-specific tooling, replaced by Maven equivalents)

- `prisma/` schema + seed → JPA entities + `WorkspaceSeeder`
- `.zscripts/`, `Caddyfile`, `tests/*.sh`, `examples/websocket` (bun demo) →
  standard Maven lifecycle; run the jar directly or behind any proxy
- `src/middleware.ts` → `SecurityHeadersFilter`

## Notes

- The database file, WAL journal and backups live in `db/` (created on
  first start). Delete `db/` and restart to reseed the demo workspace.
- AI trade reports: point `ai.base-url`/`ai.api-key` at any
  OpenAI-compatible endpoint. Without a key the app runs fine — the report
  endpoint returns the last cached/stale report or a clean 502, never a
  crash (Layer 13 graceful degradation, as in the original).
- Rate limits are in-memory single-node (as in the original); for a
  multi-instance deployment move `RateLimiter`/`TtlCache` onto Redis.
