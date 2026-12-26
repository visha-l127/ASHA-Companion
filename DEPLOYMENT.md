# ASHA Companion — Deployment Runbook (Docker + HTTPS)

Phase 3.22 package: multi-stage Dockerfiles for all 7 backend services,
`docker-compose.yml` (7 services + Caddy on a private bridge network), and a
`Caddyfile` terminating HTTPS in front of the API gateway. Intended target:
frontend on Vercel, backend on an OCI Always Free ARM VM, database on Oracle
Autonomous DB Always Free. **Synthetic/demo data only** until a separate
security review says otherwise. This stack does not add offline-first sync
and there is no trained ML model behind the "AI" service endpoints.

> **Validation status of this package:** it was authored and statically
> checked in an environment with **no Docker CLI**. Images were **not**
> built, `docker compose config` was **not** run by Docker, base-image
> tags/ARM64 availability were **not** verified against a registry, and no
> live TLS/Oracle connection was tested. The first real build (step 4) is
> where those get verified — budget time for fixes there.

## 1. Architecture and exposure rules

```
Browser ──HTTPS──> Vercel (frontend, static)
Browser ──HTTPS──> Caddy :443 ──> api-gateway:8081 ──lb:// via Eureka──> domain services
                   (OCI VM)        (Docker network only)                 auth 8082 · admin 8083
discovery-server:8761 (Docker network only, no auth of its own)          clinical 8084 · pharmacy 8085 · ai 8086
Domain services ──TLS/mTLS──> Oracle Autonomous DB (shared schema)
```

Non-negotiable exposure rules, already encoded in `docker-compose.yml`:

- **Only Caddy publishes host ports (80/443).** Eureka 8761, gateway 8081
  and services 8082–8086 are `expose`d inside the Docker network only.
  Never add `ports:` to them, not even "temporarily for debugging" on a
  public VM — use `docker compose exec` / internal curl instead (step 7).
- Caddy additionally returns 404 for `/actuator/*`, `/swagger-ui/*` and
  `/v3/api-docs/*` from the public side. Springdoc is hard-coded off in
  compose (`SPRINGDOC_ENABLED=false`), as are `SEED_MOCK_DATA=false`
  (clinical), `ALLOW_PUBLIC_REGISTRATION=false` (auth) and downstream
  `CORS_ENABLED=false` (the gateway is the single CORS owner).
- The Docker bridge network is not `internal: true`, because services need
  egress to Oracle Autonomous DB and Caddy needs egress for ACME. Inbound
  protection therefore also depends on the OCI security list + host
  firewall allowing **only 80/443 from the internet and 22 from your IP**.

## 2. Decisions and accounts needed from Meiyappan (before deploying)

Nothing in this phase creates accounts or spends money. Before a public
deployment, decide/provide:

1. **Domain name** for the API (e.g. `api.<your-domain>`) and DNS control
   to create an `A` record pointing at the VM's public IP. A domain is
   required for Caddy's automatic Let's Encrypt HTTPS.
2. **OCI account/tenancy**, region, and an Always Free ARM (Ampere A1)
   instance — capacity for free ARM shapes is often unavailable in busy
   regions, so region choice may need retries. Verify current Always Free
   limits in the OCI console; this runbook assumes a VM with at least
   ~8 GB RAM and enough boot-volume space for 7 images + build cache.
3. **Oracle Autonomous DB** (Always Free): connection style (mTLS wallet vs
   one-way TLS), the schema username, and a **fresh** DB password.
4. **Vercel account/project** for `frontend/` and its production origin
   (exact `https://…` origin for `CORS_ALLOWED_ORIGINS`).
5. **Credential-rotation + Git-history decision** (step 3) — a hard gate.
6. An email address for Let's Encrypt notices (optional, recommended).
7. Who holds the production `.env` values and where the backup copy lives
   (password manager — never chat, never the repo).

## 3. Credential rotation gate (do this before any public deployment)

Any secret value that has ever been committed to Git history must be
treated as compromised, whether or not the repo is public today. Rotation
is mandatory regardless of any later history-rewrite decision:

- Generate **fresh** values for `DB_PASSWORD`, `JWT_SECRET`,
  `INTERNAL_SERVICE_KEY` and `INITIAL_ADMIN_PASSWORD`. Never reuse a value
  from Git history, from local dev, or from each other.
- Rotating `JWT_SECRET` invalidates all outstanding tokens (expected).
- Generate on the server or in a password manager, e.g.
  `openssl rand -base64 48` for `JWT_SECRET` / `INTERNAL_SERVICE_KEY`
  (≥ 32 random bytes; both must be identical across the five domain
  services — compose injects the same values into each) and a strong
  unique password (≥ 12 chars, practically much longer) for
  `INITIAL_ADMIN_PASSWORD` and the DB user.
- Values go only into the server-side `.env` (step 5, `chmod 600`) and
  your password manager. **Never paste real values into chat, issues,
  commits, screenshots, or `docker compose config` output** (that command
  prints expanded secrets — do not share its output).

## 4. Provision the VM and install Docker

Outline only — follow current OCI/Docker documentation for exact clicks
and commands, and check Always Free eligibility as you go:

1. Create an ARM (Ampere A1) VM with an ARM64 Ubuntu LTS image, a public
   IP (reserve it if you can, so DNS survives instance recreation), and
   your SSH key. Keep the boot volume comfortably larger than the images
   plus Maven build cache will need.
2. OCI security list / NSG ingress: `80/tcp` and `443/tcp` from
   `0.0.0.0/0`; `22/tcp` from **your IP only**. No other inbound ports —
   in particular not 8761 or 8081–8086. Allow outbound traffic (Oracle DB,
   ACME, image/package downloads).
3. Host firewall: Oracle's Ubuntu images ship restrictive iptables rules;
   explicitly allow 80/443 (and keep 22 restricted) in whatever firewall
   you use (`ufw` or iptables), and confirm with `ss -tlnp` at the end
   that only 22/80/443 listen publicly.
4. Install Docker Engine + the Compose plugin from Docker's official apt
   repository for Ubuntu ARM64 (not the distro's old `docker.io` if you
   can avoid it). Verify: `docker --version`, `docker compose version`.
   Adding your user to the `docker` group is convenient but is
   root-equivalent — acceptable on a single-purpose demo VM, know that
   you're doing it.
5. Point DNS: `A` record for `API_DOMAIN` → VM public IP, and wait for it
   to resolve (`dig +short <api-domain>`) **before** first starting Caddy,
   or certificate issuance will fail (and repeated failures hit Let's
   Encrypt rate limits).
6. Clone/copy the repo onto the VM at the deployment commit. The first
   image build will most likely happen **on this VM** (native ARM64) —
   Docker is not installed on the development laptop, and x86-64 images
   built there would not run on ARM without a `buildx --platform
   linux/arm64` cross-build plus a registry/transfer step. Building on
   the VM is the simple path; expect the first build to take a while
   (7 Maven builds downloading dependencies).

## 5. Configure environment

```bash
cd <repo-root>
cp .env.example .env
chmod 600 .env
# edit .env with fresh values from step 3 (names only are documented here)
mkdir -p wallet        # Oracle wallet dir (may stay empty if unused)
```

Required variables (compose fails fast with `${VAR:?error}` if missing or
empty; there are no default secret values anywhere):

| Variable | Used by | Notes |
|---|---|---|
| `API_DOMAIN` | caddy | Public DNS name, no scheme/path |
| `CORS_ALLOWED_ORIGINS` | api-gateway | Exact Vercel origin, no trailing slash, no `*` |
| `SPRING_DATASOURCE_URL` | 5 domain services | Oracle JDBC URL (see below) |
| `SPRING_DATASOURCE_USERNAME` | 5 domain services | Schema user |
| `DB_PASSWORD` | 5 domain services | Fresh password (note the name: not `SPRING_DATASOURCE_PASSWORD`) |
| `JWT_SECRET` | 5 domain services | Fresh, ≥ 32 random bytes, identical everywhere |
| `INTERNAL_SERVICE_KEY` | 5 domain services | Fresh, ≥ 32 random bytes, identical everywhere |
| `INITIAL_ADMIN_PASSWORD` | auth-service | Bootstraps initial admin if none exists (≥ 12 chars) |

Optional variables with safe compose defaults: `JPA_DDL_AUTO=validate`,
`SPRING_JPA_DATABASE_PLATFORM`, `DB_POOL_*` / `DB_*_TIMEOUT_MS` /
`DB_MAX_LIFETIME_MS` (Hikari bounds, 5 × 4 = 20 connections max),
`JWT_EXPIRATION`, `GATEWAY_LOG_LEVEL`, `EUREKA_ENABLE_SELF_PRESERVATION`,
`TZ` (default `Asia/Kolkata`). See `.env.example` for the full list.

Oracle connection styles:

- **mTLS wallet:** download the Autonomous DB wallet, unzip it into
  `./wallet/` on the server (never commit it — `wallet/` is git-ignored
  and docker-ignored), make it readable by the container user
  (uid/gid 10001; e.g. `sudo chown -R 10001:10001 wallet && chmod 700
  wallet`), and use a JDBC URL like
  `jdbc:oracle:thin:@<db_service_name>?TNS_ADMIN=/opt/oracle/wallet`.
  Compose mounts `./wallet` read-only at `/opt/oracle/wallet`. You may
  instead set `TNS_ADMIN=/opt/oracle/wallet` in `.env` and uncomment the
  `TNS_ADMIN` line in `docker-compose.yml` — one mechanism is enough.
  This path is **unverified** until tested against a real Autonomous DB.
- **One-way TLS / plain JDBC URL:** leave `wallet/` empty and put the full
  JDBC URL in `SPRING_DATASOURCE_URL`; no `TNS_ADMIN` needed.

Sanity-check interpolation without printing secrets:

```bash
docker compose config --quiet && echo "compose file + env OK"
docker compose config --services
```

(Plain `docker compose config` prints expanded secret values — local eyes
only, never paste it anywhere.)

## 6. Build and first schema provisioning (Phase 3.21 procedure, in Compose)

All five domain services share one Oracle schema and default to
`JPA_DDL_AUTO=validate`. Against an **empty** schema, provision exactly as
Phase 3.21 prescribes: run each service **alone, once**, with
`JPA_DDL_AUTO=update`, in the order **auth → admin → clinical → pharmacy →
ai**, stopping each before starting the next, then run everything with
`validate`. Never start the whole stack with `update` (concurrent DDL race
on shared tables such as `users`), and never leave `update` in `.env` —
use a per-command shell override as below. If the schema already exists
and is complete, skip provisioning entirely; `validate` will fail fast
naming any missing table/column.

```bash
cd <repo-root>
docker compose build                 # first real build; fix/verify here
docker compose up -d discovery-server
docker compose ps                    # wait until discovery-server is (healthy)

# One service at a time. After each `up`, wait for (healthy) in
# `docker compose ps` and check `docker compose logs <service>` for
# errors before stopping it and moving to the next.
JPA_DDL_AUTO=update docker compose up -d --no-deps auth-service
docker compose ps
docker compose logs --tail=100 auth-service   # also seeds initial admin
docker compose stop auth-service

JPA_DDL_AUTO=update docker compose up -d --no-deps admin-service
docker compose ps && docker compose logs --tail=100 admin-service
docker compose stop admin-service

JPA_DDL_AUTO=update docker compose up -d --no-deps clinical-service
docker compose ps && docker compose logs --tail=100 clinical-service
docker compose stop clinical-service

JPA_DDL_AUTO=update docker compose up -d --no-deps pharmacy-service
docker compose ps && docker compose logs --tail=100 pharmacy-service
docker compose stop pharmacy-service

JPA_DDL_AUTO=update docker compose up -d --no-deps ai-service
docker compose ps && docker compose logs --tail=100 ai-service
docker compose stop ai-service
```

Notes:

- `--no-deps` stops Compose from (re)starting dependencies; discovery is
  already running. The other domain services must remain stopped during
  each provisioning run — that is the point of the procedure.
- A service that never becomes healthy during provisioning has failed
  (DB unreachable, wallet problem, DDL error): read its logs, fix the
  cause, and re-run **that service alone**. Do not proceed down the list.
- The auth provisioning run also creates the initial admin user from
  `INITIAL_ADMIN_PASSWORD`. After first login (step 8), change that
  password in the app, then replace `INITIAL_ADMIN_PASSWORD` in the
  server `.env` with a fresh random throwaway value (compose still
  requires it non-empty; the app ignores it once an admin exists).

Then start the full stack with `validate` (the default — make sure no
`JPA_DDL_AUTO=update` is sitting in `.env`):

```bash
docker compose up -d
docker compose ps        # all 8 containers up; services become (healthy)
```

`depends_on: condition: service_healthy` orders startup (discovery first)
but does **not** guarantee Eureka registration or DB readiness; the Eureka
client retries registration in the background and actuator health reports
DOWN until the DB works. Always do the explicit checks in step 7.

## 7. Startup and health verification

Inside the Docker network (the only place actuator/Eureka may be reached):

```bash
docker compose ps
docker compose exec discovery-server curl -fsS http://localhost:8761/actuator/health
docker compose exec api-gateway     curl -fsS http://localhost:8081/actuator/health
for s in auth-service:8082 admin-service:8083 clinical-service:8084 pharmacy-service:8085 ai-service:8086; do
  echo "== $s"
  docker compose exec api-gateway curl -fsS "http://${s}/actuator/health"
  echo
done
# Eureka registry should list AUTH/ADMIN/CLINICAL/PHARMACY/AI/API-GATEWAY:
docker compose exec api-gateway curl -fsS -H 'Accept: application/json' \
  http://discovery-server:8761/eureka/apps | head -c 2000; echo
```

From the public internet (only via HTTPS through Caddy):

```bash
curl -fsS https://<api-domain>/health            # gateway route -> auth health
curl -s -o /dev/null -w '%{http_code}\n' https://<api-domain>/actuator/health   # expect 404
curl -sI https://<api-domain>/health             # check security headers + TLS
# These must NOT connect from outside (timeout/refused):
curl -m 5 http://<vm-public-ip>:8761/ ; curl -m 5 http://<vm-public-ip>:8081/
```

On the VM, `ss -tlnp` should show public listeners only on 22/80/443.

## 8. Frontend on Vercel

- Import the repo in Vercel with **root directory `frontend/`**, build
  command `npm run build`, output directory `dist` (the existing
  `frontend/vercel.json` SPA rewrite stays).
- Environment variables (Production):
  - `VITE_API_BASE_URL=https://<api-domain>` (no trailing slash)
  - `VITE_DEMO_MODE=false`
- Set the backend `CORS_ALLOWED_ORIGINS` to the exact production Vercel
  origin (scheme + host, no trailing slash, e.g.
  `https://your-frontend.vercel.app`), restart the gateway
  (`docker compose up -d api-gateway`), then redeploy the frontend —
  Vite env vars are baked in at build time, so changing them requires a
  new Vercel deployment.
- Vercel **preview** deployments get changing URLs and will be blocked by
  CORS unless you add that exact preview origin to
  `CORS_ALLOWED_ORIGINS` (comma-separated). Never widen to `*`.
- First login: use the initial admin created from
  `INITIAL_ADMIN_PASSWORD`, change its password immediately, create
  synthetic demo users/data only, then do the throwaway-value swap for
  `INITIAL_ADMIN_PASSWORD` described in step 6.
- Quick CORS check:
  `curl -i -X OPTIONS https://<api-domain>/auth/login -H 'Origin: https://your-frontend.vercel.app' -H 'Access-Control-Request-Method: POST'`
  should return your origin in `Access-Control-Allow-Origin`.

## 9. Day-2 operations

- **Logs:** `docker compose logs -f --tail=200 <service>` (json-file
  rotation is configured: 10 MB × 3 per container). Treat logs as
  sensitive — they can contain usernames/IPs; do not paste them publicly
  without reading them first.
- **Restart one service:** `docker compose restart <service>`; recreate
  after env changes with `docker compose up -d <service>`.
- **Update to a new commit:** tag current images for rollback first
  (below), `git pull`/checkout the new commit, `docker compose build`,
  then `docker compose up -d`. If the release changes the schema, follow
  the one-service-at-a-time `update` procedure for the affected service
  only — never a whole-stack `update`.
- **Resource limits:** mem caps total 5120 MB (discovery 512 + gateway
  512 + 5 × 768 + Caddy 256) plus OS/Docker overhead; JVM heap follows
  the cap via `-XX:MaxRAMPercentage=75.0`. On a smaller-than-expected VM,
  lower domain `mem_limit` towards `640m`, consider a swap file, and
  watch `docker stats` during first real use. `EUREKA_ENABLE_SELF_PRESERVATION`
  keeps the existing default `true`; on a single-node Eureka that can
  retain stale instances of dead containers — if the gateway keeps
  routing to a dead IP after a crash, set it `false` in `.env` and
  recreate discovery + gateway, and record the change.
- **Certificates:** Caddy renews automatically; certs/account live in the
  `caddy_data` volume. **Never `docker compose down -v`** on the server
  unless you intend to destroy them (re-issuance is rate-limited).
  `docker compose down` without `-v` is safe.
- **Backups:** the database is the state that matters — use Autonomous
  DB's backup features and test a restore before relying on it. The
  server `.env` and `wallet/` should be backed up in your password
  manager / encrypted storage, never in Git.

### Rollback

```bash
# Before updating, snapshot current images:
for s in discovery-server api-gateway auth-service admin-service clinical-service pharmacy-service ai-service; do
  docker tag "asha-companion/$s:latest" "asha-companion/$s:prev"
done
# ... update, build, up -d, verify (step 7). If bad:
for s in discovery-server api-gateway auth-service admin-service clinical-service pharmacy-service ai-service; do
  docker tag "asha-companion/$s:prev" "asha-companion/$s:latest"
done
docker compose up -d --no-build
docker compose ps   # re-verify health
```

Caveat: image rollback does not roll back the database schema. If an
update ran a provisioning `update` that changed tables, old code may fail
`validate` against the new schema — restore the DB from backup or fix
forward; there is no automatic schema rollback in this phase (Flyway/
Liquibase baseline is a later phase, once it can be generated and verified
against the live Autonomous DB schema).

## 10. Nginx alternative (brief)

Caddy was chosen for automatic HTTPS with the least configuration. If you
prefer Nginx: run it as another compose service on `asha-internal`
(publishing 80/443 instead of Caddy), `proxy_pass http://api-gateway:8081;`
with `proxy_set_header Host/X-Real-IP/X-Forwarded-For/X-Forwarded-Proto`,
`client_max_body_size 10m;`, `proxy_read_timeout 120s;`, the same security
headers, `location` blocks returning 404 for `/actuator/`, `/swagger-ui`
and `/v3/api-docs`, and Certbot (webroot or DNS challenge) for Let's
Encrypt issuance/renewal plus a reload hook. That is more moving parts to
operate; only switch for a concrete reason.

## 11. Known remaining gaps (not solved by this phase)

- Login throttling is implemented in auth-service (Phase 3.23, section 12)
  but is in-memory and per-instance; it is not a substitute for edge rate
  limiting if the deployment ever grows beyond one small VM.
- No CI/CD, no image registry, no monitoring/alerting beyond healthchecks
  and logs; deploys are manual per this runbook.
- Schema migrations (Flyway/Liquibase) deferred until a baseline can be
  generated from the real Autonomous DB schema and verified.
- Deactivated-user re-check in clinical/pharmacy/ai remains an open item
  from the Phase 3.18 audit (role/status still ride in the JWT until it
  expires, default 1 h). `mustChangePassword` enforcement and
  password-policy consistency were closed in Phase 3.23 (section 12).

## 12. Phase 3.23 auth hardening: what changed for the operator

Simple explanation first. Four login-safety improvements and a checking
script:

1. **Too many wrong passwords now pauses that login.** After 5 wrong tries
   in a row for the same username from the same internet address, further
   tries are refused for 15 minutes - even with the right password - and
   the error message stays the same vague "Invalid username or password",
   so attackers learn nothing. One successful login resets the count.
2. **New passwords must be at least 12 characters** everywhere (registering,
   admin/supervisor creating or resetting an account, and changing your own
   password), matching the initial-admin rule that already existed.
   Passwords people already have keep working until they next change them.
   The temporary passwords the web app generates are now 14 characters so
   they still pass. Demo-mode sample passwords are unchanged and still work
   in demo mode only; they are synthetic and must never be real passwords.
3. **Temporary passwords really are temporary now.** The initial admin and
   every account an admin/supervisor creates or resets must set a new
   password at first login. Until they do, the backend itself (every
   service, not just the web page) refuses everything except reading their
   own profile and changing the password. Changing it returns a fresh
   login token automatically in the web app.
4. **Usernames ignore capital letters.** New accounts are stored in
   lowercase, so `Asha.One` and `asha.one` can never be two accounts, and
   logging in works with any capitalisation.
5. **`scripts/smoke_test.py`** checks a deployment end-to-end (health,
   admin login/profile, pharmacist refused clinical data, supervisor sees
   only their own PHC) using credentials from environment variables. It is
   read-only and creates nothing.

Technical notes and operator actions:

- **Schema:** Phase 3.23 adds one nullable column, `users.must_change_password`
  (all five domain services map it identically; existing rows read as
  false). On a database that already exists, add the column BEFORE starting
  the full stack on `validate`, using the same one-service procedure as
  section 6: `JPA_DDL_AUTO=update docker compose up -d --no-deps auth-service`,
  wait for healthy, stop it, then start the stack normally. On a fresh
  empty schema the section 6 provisioning already creates it. Do not leave
  `update` in `.env`. (The exact Oracle column type is whatever Hibernate
  generates for a Boolean on your ADB version; let the provisioning run
  create it rather than hand-writing DDL.)
- **Existing mixed-case usernames** keep working (login falls back to a
  case-insensitive match), but before deploying, check none differ only by
  capitalisation - such duplicates would make that fallback ambiguous.
  Read-only check in SQL Worksheet:
  `SELECT LOWER(username), COUNT(*) FROM users GROUP BY LOWER(username) HAVING COUNT(*) > 1;`
  Expect zero rows; if any appear, rename the duplicates first (operator
  decision, synthetic data only on this deployment).
- **Rate-limit settings** (auth-service only): `LOGIN_MAX_FAILED_ATTEMPTS`
  (default 5) and `LOGIN_LOCKOUT_SECONDS` (default 900), passable through
  the root `.env`. State is in-memory in the single auth-service container:
  it resets on restart and would need a shared store if auth-service were
  ever scaled out. A locked-out legitimate user simply waits out the
  window; there is no admin unlock.
- **Client IP and proxy headers:** compose sets
  `LOGIN_TRUST_PROXY_HEADERS=true` for auth-service because in this
  topology auth-service has no published port and is reachable only via
  Caddy -> api-gateway, and Caddy overwrites `X-Real-IP` with the real
  client address, so clients cannot spoof it. `X-Forwarded-For` is never
  trusted. In any other topology (local dev, direct port access) keep it
  `false`; the limiter then keys on the TCP peer address, which behind a
  proxy means per-username throttling only. Whether the gateway forwards
  `X-Real-IP` unchanged to auth-service is verified by the smoke test
  only indirectly - confirm in auth-service logs/behaviour on first
  deployment; the safe fallback is per-username throttling, never a bypass.
- **Tokens issued before this phase** carry no `mustChangePassword` claim
  and are treated as not-flagged until they expire (default 1 h). Accounts
  created/reset after deployment are flagged immediately.
- **Smoke test:** after section 7 verification and after changing the
  initial admin password in the web app, run from any machine with
  Python 3 (standard library only), with values in the environment, never
  in the file or in chat:

  ```bash
  ASHA_BASE_URL=https://<api-domain> \
  ASHA_ADMIN_USERNAME=admin \
  ASHA_ADMIN_PASSWORD='<current admin password>' \
  python3 scripts/smoke_test.py
  ```

  Optionally add `ASHA_SMOKE_PHARMACIST_USERNAME/PASSWORD` and
  `ASHA_SMOKE_SUPERVISOR_USERNAME/PASSWORD` (synthetic accounts) to enable
  the RBAC/PHC-scope checks; without them those checks report SKIP. The
  script never prints passwords or tokens and writes nothing, so there is
  no cleanup. Note repeated wrong-password smoke runs count toward the
  login lockout like any other attempt.
