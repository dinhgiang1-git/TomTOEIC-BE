# TomTOEIC Backend

Backend service for **TomTOEIC**, built with **Java 21**, **Spring Boot 3.5**, **Spring Security (JWT + HttpOnly cookies)**, **Spring JDBC (`JdbcClient`)**, **Flyway**, and **PostgreSQL 16**.

It serves authentication, vocabulary/FSRS spaced repetition, grammar & boss practice, listening/shadowing studios, TOEIC mock exams, writing/speaking/workplace coaching, floating dictionary, leaderboard, support inbox, growth/referrals, and PayOS billing.

---

## Prerequisites

- **Java 21** (Temurin / OpenJDK 21)
- **PostgreSQL 16+** (with `pg_trgm` available for dictionary trigram search)
- **Maven Wrapper** (`./mvnw` on Linux/macOS or `.\mvnw.cmd` on Windows — bundled in this repo)

---

## Local Setup

### 1. Create the PostgreSQL database

```sql
CREATE DATABASE "TomTOEIC";
```

Flyway runs automatically on startup using `auth` as its default schema (`spring.flyway.schemas=auth`) and applies all migrations under `src/main/resources/db/migration/` (`V1` through `V46+`), creating domain schemas (`auth`, `vocabulary`, `grammar`, `listening`, `exam`, `dictionary`, `billing`, `support`, `analytics`, etc.).

### 2. Create `.env.local`

Copy `.env.example` to `.env.local` (never commit `.env.local` — it is gitignored):

```powershell
Copy-Item .env.example .env.local
```

```bash
cp .env.example .env.local
```

At minimum, set:
- `DB_PASSWORD` — your local PostgreSQL password
- `JWT_SECRET` — a random secret of **at least 32 bytes** (e.g., `openssl rand -base64 48`)

Spring Boot loads `.env.local` automatically via `spring.config.import: optional:file:.env.local[.properties]`.

---

## Running Locally

### Windows PowerShell (`run.ps1`)

```powershell
# Standard local dev server on http://localhost:2929
.\run.ps1

# Build executable JAR (runs tests and packages target/*.jar)
.\run.ps1 -Package

# HTTPS tunnel/reverse-proxy profile (requires DEV_PUBLIC_ORIGIN=https://... in .env.local or env)
.\run.ps1 -Public

# Local-only AI model overrides
.\run.ps1 -GrammarFlash
.\run.ps1 -GrammarDecision
```

### Linux / macOS / Direct Maven

```bash
./mvnw spring-boot:run
```

The API listens on `http://localhost:2929` by default (`SERVER_PORT=2929`).

---

## Environment Variables

### Server & Reverse Proxy

| Variable | Default | Description |
| --- | --- | --- |
| `SERVER_PORT` | `2929` | HTTP listen port. |
| `FORWARD_HEADERS_STRATEGY` | `native` | Reverse-proxy forwarded header handling (`native` or `none`). |
| `TRUSTED_PROXY_REGEX` | `127[.]0[.]0[.]1\|::1\|0:0:0:0:0:0:0:1` | Exact peer IP regex trusted for `X-Forwarded-*` headers. Never match all IPs in production. |
| `DEV_PUBLIC_ORIGIN` | *(empty)* | Optional `https://...` origin required only when running `.\run.ps1 -Public`. |

### Database & Flyway

| Variable | Default | Description |
| --- | --- | --- |
| `DB_URL` | `jdbc:postgresql://localhost:5432/TomTOEIC` | PostgreSQL JDBC connection URL. |
| `DB_USERNAME` | `postgres` | PostgreSQL username. |
| `DB_PASSWORD` | *(required)* | PostgreSQL password. |

### Authentication, CORS, Cookies & Google OAuth

| Variable | Default | Description |
| --- | --- | --- |
| `JWT_SECRET` | *(required)* | Signing key for JWT access tokens (minimum 32 bytes). |
| `APP_SECURITY_HMAC_SECRET` | *(empty)* | Optional dedicated HMAC secret for non-JWT signed tokens (dictionary / grammar boss). Falls back to domain-separated key derivation from `JWT_SECRET` when unset. |
| `ALLOWED_ORIGINS` | `http://localhost:3000` | Comma-separated allowed CORS & CSRF origins. Supports explicit LAN shorthand `http://192.168.1.*:3000` (`.1`–`.254`). |
| `COOKIE_SECURE` | `false` | Set `true` in HTTPS production environments. |
| `COOKIE_SAME_SITE` | `Lax` | Cookie `SameSite` policy (`Lax`, `Strict`, or `None`; `None` requires `COOKIE_SECURE=true`). |
| `GOOGLE_CLIENT_ID` | *(empty)* | Google OAuth 2.0 Web Client ID for Sign-In with Google. |
| `ADMIN_GOOGLE_EMAIL` | `tomtoeic.work@gmail.com` | Bootstrap admin email for Google OAuth sign-in. |

### Rate Limiting

| Variable | Default | Description |
| --- | --- | --- |
| `APP_RATE_LIMIT_ENABLED` | `true` | Enables per-IP sliding-window rate limiting (HTTP `429` + `Retry-After`) on auth, leaderboard, and growth preview endpoints. Automatically disabled in `application-test.yml` unless explicitly enabled by rate-limit tests. |

### Billing, PayOS & Fail-Closed Stub Mode

> **Fail-Closed Security:** `BILLING_STUB_MODE` defaults to `false` and **never** auto-enables when PayOS credentials are missing. `POST /api/billing/orders/{id}/simulate-pay` is strictly rejected unless `BILLING_STUB_MODE=true` is explicitly configured. Never enable `BILLING_STUB_MODE=true` in production.

| Variable | Default | Description |
| --- | --- | --- |
| `BILLING_STUB_MODE` | `false` | Explicitly enable local stub payment links & `simulate-pay` for dev/test only. |
| `PAYOS_CLIENT_ID` | *(empty)* | PayOS merchant Client ID. |
| `PAYOS_API_KEY` | *(empty)* | PayOS API key. |
| `PAYOS_CHECKSUM_KEY` | *(empty)* | PayOS HMAC checksum key used for payment link & webhook signature verification. |
| `PAYOS_BASE_URL` | `https://api-merchant.payos.vn` | PayOS API base URL. |
| `BILLING_WEBHOOK_SECRET` | *(empty)* | Optional override webhook HMAC key (falls back to `PAYOS_CHECKSUM_KEY`). |
| `BILLING_RETURN_URL` | `http://localhost:3000/nang-cap?status=success` | Redirect URL after successful PayOS checkout. |
| `BILLING_CANCEL_URL` | `http://localhost:3000/nang-cap?status=cancel` | Redirect URL when PayOS checkout is cancelled. |
| `BILLING_ORDER_EXPIRY_MINUTES` | `30` | Minutes before an unpaid checkout order expires. |
| `BILLING_FREE_AI_DAILY_LIMIT` | `5` | Free daily AI action allowance. |
| `BILLING_COHORT_FROM` | `2026-12-17T00:00:00Z` | ISO-8601 timestamp gating new-cohort content limits. |
| `BILLING_COHORT_PERCENT` | `100` | Percentage rollout for new-cohort policy. |
| `BILLING_ENFORCE_V2` | `false` | Enforce v2 quota policy. |
| `BILLING_SELL_V2` | `false` | Enable v2 plan catalog. |
| `BILLING_CREDITS_V3` | `true` | Enable weighted AI credit pool & top-up wallet ledger. |
| `BILLING_CONTENT_V2` | `true` | Enable v2 content access gating. |
| `BILLING_REQUIRE_AI_LOGIN` | `true` | Require authenticated accounts for AI-powered features. |

### AI Providers (Server-Only)

All external AI calls go through the shared `LlmClient` with timeouts and circuit-breaker protection, gracefully falling back to deterministic/heuristic grading during provider outages.

| Variable | Default | Description |
| --- | --- | --- |
| `GRAMMAR_AI_ENABLED` | `false` | Enables LLM semantic grading for grammar, writing, speaking, and workplace coaching. |
| `GRAMMAR_AI_PROVIDER` | `openai` | Primary provider: `openai`, `gemini`, or `gemini-decision`. |
| `GRAMMAR_AI_API_KEY` | *(empty)* | OpenAI API key (also falls back to `OPENAI_API_KEY`). |
| `GRAMMAR_AI_MODEL` | *(empty)* | Primary model identifier (e.g., `gpt-4o-mini`, `gemini-2.5-flash-lite`, `gemini-decision-2`). |
| `GEMINI_API_KEY` | *(empty)* | Gemini API key (used by `gemini` and `gemini-decision` providers). |
| `GRAMMAR_AI_DECISION_FALLBACK` | `gemini` | Fallback provider for `gemini-decision` (`gemini`, `openai`, or `none`). |
| `GRAMMAR_AI_FALLBACK_MODEL` | `gemini-2.5-flash-lite` | Model used by the decision fallback provider. |
| `GRAMMAR_AI_ACCEPT` | `0.95` | Confidence threshold for auto-accepting answers in decision mode. |
| `GRAMMAR_AI_REJECT` | `0.05` | Confidence threshold for auto-rejecting answers in decision mode. |
| `APP_DICTIONARY_AI_ENABLED` | `false` | Enables AI contextual translation for the floating dictionary. |
| `APP_DICTIONARY_AI_PROVIDER` | `openai` | Dictionary AI provider (`openai` or `gemini`). |
| `APP_DICTIONARY_AI_MODEL` | *(empty)* | Dictionary AI model identifier. |
| `APP_DICTIONARY_AI_API_KEY` | *(empty)* | Dictionary AI provider API key. |

### Support Inbox SMTP

| Variable | Default | Description |
| --- | --- | --- |
| `SUPPORT_EMAIL_TO` | `tomtoeic.work@gmail.com` | Recipient address for new learner support notifications. |
| `SUPPORT_EMAIL_FROM` | *(empty)* | Sender `From` address. |
| `SUPPORT_DASHBOARD_URL` | `http://localhost:3000/admin/?tab=support` | Admin dashboard link included in notification emails. |
| `MAIL_HOST` | *(empty)* | SMTP server host (leave empty to disable outbound email delivery). |
| `MAIL_PORT` | `587` | SMTP server port. |
| `MAIL_USERNAME` | *(empty)* | SMTP login username. |
| `MAIL_PASSWORD` | *(empty)* | SMTP login password / app password. |
| `MAIL_SMTP_AUTH` | `true` | Enable SMTP authentication. |
| `MAIL_STARTTLS` | `true` | Enable STARTTLS upgrade. |

### Spring Boot Actuator & Observability

| Variable | Default | Description |
| --- | --- | --- |
| `MANAGEMENT_ENDPOINTS_WEB_EXPOSURE_INCLUDE` | `health,info,metrics` | Exposed Actuator web endpoints. |
| `MANAGEMENT_ENDPOINT_HEALTH_SHOW_DETAILS` | `when_authorized` | Health detail visibility policy. |

Security mapping:
- `GET /api/health` and `GET /actuator/health` are publicly accessible for load-balancer/container liveness probes.
- All other `/actuator/**` endpoints (`info`, `metrics`, etc.) require an authenticated `ADMIN` or `OWNER` role.

---

## Testing

### 1. Fast H2 Unit & Integration Suite (Default)

Runs all unit and Spring MockMvc integration tests against an in-memory H2 database (no PostgreSQL needed):

```powershell
# Windows
.\mvnw.cmd test
```

```bash
# Linux / macOS
./mvnw test
```

### 2. Full PostgreSQL + Flyway Integration Suite

Opt-in PostgreSQL tests (`Phase0PostgresIntegrationTest`, `DictionaryPostgresIntegrationTest`, etc.) verify all 46+ Flyway migrations, `pg_trgm` trigram indexes, atomic corpus imports, and concurrent PostgreSQL locking.

They create disposable `tomtoeic_*` databases and drop them with `DROP DATABASE ... WITH (FORCE)` after each test, so they **never** modify your application database. The configured user needs `CREATEDB` / superuser permissions, and `TEST_POSTGRES_URL` must **not** contain query parameters:

```powershell
# Windows PowerShell
$env:TEST_POSTGRES_URL = "jdbc:postgresql://localhost:5432/postgres"
$env:TEST_POSTGRES_USER = "postgres"
$env:TEST_POSTGRES_PASSWORD = "your-local-postgres-password"
.\mvnw.cmd test
```

```bash
# Linux / macOS
TEST_POSTGRES_URL=jdbc:postgresql://localhost:5432/postgres \
TEST_POSTGRES_USER=postgres \
TEST_POSTGRES_PASSWORD=postgres \
./mvnw test
```

### Continuous Integration

GitHub Actions (`.github/workflows/ci.yml`) automatically runs the full `./mvnw -B -ntp test` suite on Java 21 with a **PostgreSQL 16** service container and `TEST_POSTGRES_*` configured so every push and pull request exercises both H2 tests and real PostgreSQL Flyway migrations.

---

## Operational Security Checklist

- Never commit `.env.local`, private keys, `storage/`, or `target/`.
- In production, set `COOKIE_SECURE=true`, `BILLING_STUB_MODE=false`, `APP_RATE_LIMIT_ENABLED=true`, and unique 32+ byte random secrets for `JWT_SECRET` and `APP_SECURITY_HMAC_SECRET`.
- Restrict `ALLOWED_ORIGINS` and `TRUSTED_PROXY_REGEX` to exact production origins and reverse-proxy peer IPs.
