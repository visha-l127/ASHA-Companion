# ASHA Companion Backend - Run Guide (VS Code / Windows)

This run guide provides step-by-step instructions to run and present the **ASHA Companion** microservices backend directly from VS Code on Windows.

---

## 1. Prerequisites

- **JDK**: Java 17 (OpenJDK or Oracle JDK)
- **Build Tool**: Apache Maven (included via `mvnw.cmd` wrapper in each microservice)
- **Database**: Oracle Database configured via `backend/.env` (see `backend/.env.example`)
- **IDE**: Visual Studio Code (with Java Extension Pack recommended)

---

## 2. Infrastructure & Port Breakdown

| Service Name | Directory | Port | Description |
|---|---|---|---|
| **Discovery Server** | `backend/discovery-server` | `8761` | Eureka Service Registration & Discovery |
| **API Gateway** | `backend/api-gateway` | `8081` | Spring Cloud Gateway (Single Entry Point) |
| **Auth & Healthcare Service** | `backend/auth-service` | `8082` | Core Business & Authentication Service |
| **Oracle Database** | External / Local | `<DB_PORT>` | Database (`<SPRING_DATASOURCE_URL>`, Schema: `<SPRING_DATASOURCE_USERNAME>`) |

---

## 2A. Schema provisioning (`JPA_DDL_AUTO`) — read before first run

All five domain services (auth `8082`, admin `8083`, clinical `8084`, pharmacy
`8085`, ai `8086`) share one Oracle schema and some tables (`users` in all
five, `phcs` in auth and admin). The shipped default is therefore
`spring.jpa.hibernate.ddl-auto=${JPA_DDL_AUTO:validate}` in every service:
normal local, demo, and production runs never alter the schema at startup, and
a service fails fast if a table or column it maps is missing. Never start
several services together with `JPA_DDL_AUTO=update` — concurrent DDL on the
shared tables can race.

- **Existing, complete schema (the usual local/demo case):** keep
  `JPA_DDL_AUTO=validate` in `backend/.env` (or leave it unset) and start the
  stack as in section 3. No provisioning run is needed.
- **Empty schema (first provisioning) or a deliberate schema change:** with all
  other domain services stopped, run each service **alone, once**, with
  `JPA_DDL_AUTO=update`, in this order: auth, admin, clinical, pharmacy, ai.
  For example, in PowerShell: `$env:JPA_DDL_AUTO="update"; .\mvnw.cmd spring-boot:run`
  inside that service's directory. Each run creates only that service's
  tables/sequences (auth also seeds the initial admin from
  `INITIAL_ADMIN_PASSWORD`; keep `SEED_MOCK_DATA=false`). Wait until it has
  started successfully, stop it (`Ctrl+C`), and only then do the next service.
  Afterwards set `JPA_DDL_AUTO=validate` again before starting the full stack.
- If a service then fails validation naming a missing table/column, the schema
  is incomplete for that service: repeat the single-service `update` run for
  that service alone (others stopped), then return to `validate`. Do not "fix"
  it by leaving `update` on for the whole stack.
- Versioned migrations (Flyway/Liquibase) remain the long-term goal, but are
  deliberately not introduced yet: hand-written DDL for every table cannot be
  verified without a live Oracle instance, and a wrong baseline would be worse
  than this controlled, one-service-at-a-time procedure.

---

## 3. Step-by-Step Startup Sequence in VS Code

Open VS Code and launch **3 separate integrated terminal panels** (`Ctrl + Shift + \`` or `Terminal -> New Terminal`).

### Terminal 1: Discovery Server (Port 8761)
```powershell
cd "c:\Projects\ASHA Companion\backend\discovery-server"
.\mvnw.cmd spring-boot:run
```
*Wait ~10 seconds until you see `Started DiscoveryServerApplication`.*
Verify in browser: `http://localhost:8761`

### Terminal 2: Auth & Healthcare Service (Port 8082)
```powershell
cd "c:\Projects\ASHA Companion\backend\auth-service"
.\mvnw.cmd spring-boot:run
```
*Wait ~15 seconds until you see `Started AuthServiceApplication`.*

### Terminal 3: API Gateway (Port 8081)
```powershell
cd "c:\Projects\ASHA Companion\backend\api-gateway"
.\mvnw.cmd spring-boot:run
```
*Wait ~10 seconds until you see `Started ApiGatewayApplication`.*

---

## 4. Confirm Service Health & Eureka Registration

1. Open `http://localhost:8761` in your web browser.
2. Confirm the **Instances currently registered with Eureka** table shows:
   - `API-GATEWAY` -> Status: `UP (1) - 8081`
   - `AUTH-SERVICE` -> Status: `UP (1) - 8082`
3. Call the health endpoint through API Gateway:
   ```bash
   curl http://localhost:8081/health
   ```
   Output: `{"status": "UP", "service": "auth-service"}`

---

## 5. API Documentation & Interactive Testing (Swagger UI)

Navigate to:
```text
http://localhost:8081/swagger-ui.html
```

### Authorization Procedure:
1. Execute `POST /auth/login` with credentials:
   ```json
   {
     "username": "admin",
     "password": "<INITIAL_ADMIN_PASSWORD>"
   }
   ```
2. Copy the `token` field from the JSON response.
3. Click **Authorize** (top right of Swagger UI).
4. Paste the JWT token into the `Value` box and click **Authorize**.
5. All protected endpoints are now fully authorized.

---

## 6. Automated Verification Suite Execution

To run the complete 33-point end-to-end regression and security verification suite:
```powershell
# Set required test credentials in your shell first (never commit real passwords):
#   $env:ASHA_TEST_ADMIN_PASSWORD = "<ADMIN_PASSWORD>"
#   $env:ASHA_TEST_USER_PASSWORD  = "<TEST_USER_PASSWORD>"
python backend/final_backend_verification.py
```
Expected result: **`PASSED: 33 / 33`**
