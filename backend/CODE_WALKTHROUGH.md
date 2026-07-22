# Backend Code Walkthrough (Step by Step)

A guided tour of the **Spring Boot backend** (Tier B) for the GardenThermal
system. Read it top-to-bottom the first time; afterwards use it as a reference.

The backend's job: expose a **REST API** the frontend and sensors call, store
users/zones in a relational database via **JPA/Hibernate**, and push/read the
high-volume temperature stream in **TimescaleDB** via raw SQL.

---

## 0. The big picture

```
Frontend  ─┐
Sensors   ─┼──HTTP REST──▶  Spring Boot backend  ──JPA──▶  users, zones tables
Grafana   ─┘ (reads DB directly)        │
                                        └──raw JDBC──▶  surface_temperatures (hypertable)
```

Three "domains", each in its own package:

| Package    | Responsibility                              | Storage path        |
|------------|---------------------------------------------|---------------------|
| `user`     | Registration + user CRUD                    | JPA (`users`)       |
| `zone`     | Garden zones/surfaces CRUD                  | JPA (`zones`)       |
| `reading`  | Sensor readings ingest + analytics          | raw JDBC (hypertable) |

Supporting packages: `config` (security, seeding) and `common` (error handling),
plus the entry point `ThermalApplication`.

### Suggested reading order
1. Build & runtime: `pom.xml`, `Dockerfile`
2. Entry point: `ThermalApplication.java`
3. Configuration: `application.yml`, `application-local.yml`, `schema-h2.sql`, `SecurityConfig`, `DataSeeder`
4. Cross-cutting: `common/ApiException`, `common/GlobalExceptionHandler`
5. A full domain, front to back: `user` → `zone` → `reading`

### The layered pattern (every domain follows it)
```
Controller  (HTTP layer: routes, status codes, validation)
   │  calls
Service     (business logic, transactions, rules)   ← users only; zones use repo directly
   │  calls
Repository  (data access: Spring Data JPA)
   │
Entity      (a row in a table)   +   DTO (the JSON shape on the wire)
```

---

## 1. `pom.xml` — the project & its dependencies

Maven build file. Key things to notice:

- **Parent** `spring-boot-starter-parent` 3.3.2 — gives managed dependency
  versions and sensible defaults, so our own `<dependency>` entries need no versions.
- **Java 17** (`<java.version>17</java.version>`).
- **Starters** (bundles of libraries):
  - `web` → REST controllers + embedded Tomcat server.
  - `data-jpa` → Hibernate/JPA for relational tables.
  - `security` → authentication/authorization + password hashing.
  - `validation` → `@NotBlank`, `@Email`, etc. on request bodies.
  - `actuator` → health/info endpoints (`/actuator/health`) used by Kubernetes probes.
- **Drivers**: `postgresql` (production) and `h2` (local dev) — both `runtime` scope.
- **spring-boot-maven-plugin** → packages an executable "fat" jar.

> Takeaway: adding a starter is how you switch on a whole capability in Spring Boot.

---

## 2. `Dockerfile` — how the jar becomes a container

Two-stage build:
1. **build stage** (`maven:3.9-eclipse-temurin-17`): downloads dependencies
   (`dependency:go-offline`, cached as a layer), then `mvn clean package` builds
   `thermal-backend-1.0.0.jar`.
2. **runtime stage** (`eclipse-temurin:17-jre-jammy`): copies just the jar,
   exposes 8080, runs `java -jar app.jar`.

> Why two stages? The final image ships only a small JRE + the jar — no Maven,
> no source — so it's smaller and has less attack surface.

---

## 3. `ThermalApplication.java` — the entry point

```java
@SpringBootApplication
public class ThermalApplication {
    public static void main(String[] args) {
        SpringApplication.run(ThermalApplication.class, args);
    }
}
```

- `@SpringBootApplication` = component scanning + auto-configuration + config.
- `SpringApplication.run(...)` boots the app: starts Tomcat, connects the DB,
  wires all the `@Component`/`@Service`/`@RestController` beans together.
- **Component scanning** starts at this package (`com.garden.thermal`) and covers
  everything beneath it — which is why every class lives under that root.

---

## 4. Configuration

### 4a. `application.yml` — default (production) config
- `spring.datasource.*` → PostgreSQL, with values taken from environment
  variables and safe local defaults, e.g.
  `url: ${SPRING_DATASOURCE_URL:jdbc:postgresql://localhost:5432/garden}`.
  (In Kubernetes these env vars come from the ConfigMap + the External Secret.)
- `spring.jpa.hibernate.ddl-auto: update` → Hibernate creates/updates the
  `users` and `zones` tables from the entity classes. (The TimescaleDB objects
  are owned by the `db/init` SQL, not by Hibernate.)
- `app.cors.allowed-origins` → which frontend origins may call the API.
- `app.seed.enabled` → toggles the demo data seeder (section 4e).
- `management.endpoints.web.exposure.include: health,info` → exposes
  `/actuator/health` (used by the K8s liveness/readiness probes).

### 4b. `application-local.yml` — the `local` profile (no Docker)
Activated with `--spring.profiles.active=local`. Overrides the datasource to a
**file-based H2** database (`jdbc:h2:file:./data/garden`) so you can run the
backend with zero infrastructure and still keep data across restarts.
- `defer-datasource-initialization: true` + `spring.sql.init` → run our
  `schema-h2.sql` *after* Hibernate creates its tables.
- `h2.console.enabled` → a web DB browser at `/h2-console`.

### 4c. `schema-h2.sql` — H2 stand-in for the hypertable
H2 has no TimescaleDB, so this creates a **plain** `surface_temperatures` table
(same columns, no time-partitioning) so `ReadingService`'s inserts work locally.
Analytics that use `time_bucket()` only work against the real TimescaleDB.

### 4d. `config/SecurityConfig.java` — Spring Security setup
This is now a **stateless authenticated** setup (see §5A for the full auth flow).
Beans:
1. **`filterChain`** — the HTTP security rules:
   - `cors(...)` → enable CORS using our source (below).
   - `csrf(disable)` → CSRF off (stateless REST, token-based — no session cookies).
   - `frameOptions(sameOrigin)` → lets the H2 console render in a frame locally.
   - `sessionCreationPolicy(STATELESS)` → no server sessions; the token carries identity.
   - `authorizeHttpRequests(...)` → **only `/api/auth/**` (register/login),
     `/actuator/**`, `/h2-console/**` are public**; everything else requires
     authentication.
   - `addFilterBefore(apiKeyAuthFilter, ...)` and `addFilterBefore(jwtAuthFilter, ...)`
     → install the two authentication filters (§5A).
2. **`authenticationProvider`** — a `DaoAuthenticationProvider` wiring the
   `UserDetailsService` + `passwordEncoder` (used to verify login credentials).
3. **`authenticationManager`** — exposed so `AuthController.login` can authenticate.
4. **`corsConfigurationSource`** — allowed origins + methods GET/POST/PUT/DELETE/OPTIONS.
5. **`passwordEncoder`** — `BCryptPasswordEncoder`; hashes passwords (never plaintext).
   - `app.jwt.secret` / `app.jwt.expiration-ms` in `application.yml` configure token signing.

### 4e. `config/DataSeeder.java` — demo data on first boot
- `@ConditionalOnProperty("app.seed.enabled"=true)` → only runs when enabled.
- Returns an `ApplicationRunner` bean (runs once at startup).
- If zones already exist, it does nothing (idempotent).
- Otherwise it inserts 4 sample zones, then generates **~14 days of hourly
  readings per zone** using a sine-wave "diurnal" curve + random noise, and bulk
  inserts them via `ReadingService.ingestBatch(...)` — so dashboards have data
  immediately.

---

## 5. Cross-cutting error handling (`common`)

### 5a. `ApiException.java`
A simple `RuntimeException` that also carries an HTTP `status` code. Services
throw `new ApiException(404, "User not found")` to signal an HTTP outcome without
depending on the web layer.

### 5b. `GlobalExceptionHandler.java`
`@RestControllerAdvice` = one place that turns exceptions into JSON responses:
- `ApiException` → uses its status + message.
- `MethodArgumentNotValidException` (bean-validation failures) → `400` plus a
  `fields` map of `{fieldName: message}`.
- any other `Exception` → `500`.
Every response has a consistent `{timestamp, status, message}` body.

> Takeaway: controllers stay clean — they never write try/catch for these;
> this advice centralizes it.

---

## 5A. Authentication & per-user data isolation

The app is **multi-tenant**: once logged in, a user sees only their **own** data.
Two ways to authenticate, both landing on the same `AuthUser` principal:

| Caller            | Credential                         | Header                     |
|-------------------|------------------------------------|----------------------------|
| Humans (frontend) | JWT bearer token (from login)      | `Authorization: Bearer …`  |
| Devices (sensors/firmware) | per-user device API key   | `X-Api-Key: gt_…`          |

### The pieces
- **`config/JwtService`** — signs/verifies JWTs (HMAC-SHA256). Subject = username,
  plus a `uid` claim = user id. Config from `app.jwt.*`.
- **`config/JwtAuthFilter`** — per request: if a valid `Bearer` token is present,
  loads the user and puts an `Authentication` in the `SecurityContext`.
- **`config/ApiKeyAuthFilter`** — per request: if a valid `X-Api-Key` maps to a
  user, authenticates as that user (so unattended devices don't need to log in).
- **`user/AuthUser`** — the principal stored in the context; carries the user
  **id** (the key to scoping every query).
- **`user/UserDetailsServiceImpl`** — loads a user by username for login + JWT.
- **`common/SecurityUtil.currentUserId()`** — how handlers read "who am I".

### Login flow (humans)
1. `POST /api/auth/login {username, password}` → `AuthController.login`.
2. The `AuthenticationManager` verifies the password (BCrypt) via the provider.
3. On success → `JwtService.generate(...)` → returns `{ token, user }` (`LoginResponse`).
4. Frontend stores the token and sends it as `Authorization: Bearer …` thereafter.
5. `POST /api/auth/register` does the same and **returns a token too** (auto-login).
   Bad credentials → `GlobalExceptionHandler` maps the `AuthenticationException` to **401**.

### Device flow (sensors/firmware)
- Each user has a **device `apiKey`** (generated at registration; viewable and
  rotatable at `GET /api/users/me` → `POST /api/users/me/api-key`).
- A sensor sends `X-Api-Key`; `ApiKeyAuthFilter` authenticates it as the owning
  user. Ingestion then verifies the target zone belongs to that user, so a device
  can only write to its owner's zones.

### How isolation is enforced
Every read/write handler calls `SecurityUtil.currentUserId()` and filters by it:
- Zones: `findByOwnerId` / `findByIdAndOwnerId` (§7).
- Readings: ingestion + analytics require an **owned** zone (§8).
- Users: only `/me` (§6f) — no cross-user access.

---

## 6. The `user` domain (full vertical slice)

This is the best domain to understand the layers because it uses **all** of them.

### 6a. `User.java` — the entity (a row in `users`)
- `@Entity @Table(name="users")` → maps the class to the table.
- `@Id @GeneratedValue(IDENTITY)` → auto-increment primary key.
- `username` and `email` are `unique`, `not null`.
- Stores **`passwordHash`**, never the raw password.
- `createdAt` defaults to `Instant.now()` and is `updatable=false`.

### 6b. `UserRepository.java` — data access
```java
public interface UserRepository extends JpaRepository<User, Long> {
    boolean existsByUsername(String username);
    boolean existsByEmail(String email);
}
```
- Extending `JpaRepository` gives `save/findById/findAll/deleteById/...` for free.
- The two `existsBy...` methods are **derived queries** — Spring writes the SQL
  from the method name. No implementation needed.

### 6c. DTOs — the JSON shapes (Java `record`s)
DTOs decouple the API contract from the entity (so we never leak the password hash).
- **`RegisterRequest`** (input): `username` (3–50), `email` (valid), `password`
  (8–100), optional `fullName` — with `@NotBlank/@Email/@Size` validation.
- **`UpdateUserRequest`** (input): all fields optional → **partial update**;
  only non-null values are applied.
- **`UserResponse`** (output): `id, username, email, fullName, apiKey, createdAt`
  — **no password**. Includes the device `apiKey` (shown only to the owner via
  `/me`) so they can configure sensors. `UserResponse.from(user)` maps entity → DTO.
- **`LoginRequest`** (input): `username`, `password`.
- **`LoginResponse`** (output): `{ token, user }` — the JWT + the user.

### 6d. `UserService.java` — business logic
- Constructor-injected `UserRepository` + `PasswordEncoder`.
- `@Transactional` methods wrap DB work in a transaction (`readOnly` for reads).
- `register(...)`: rejects duplicate username/email with `409`, **BCrypt-hashes**
  the password, generates a device **`apiKey`**, saves.
- `update(id, req)`: loads the user (`404` if missing), applies only provided
  fields, re-checks email uniqueness, re-hashes password if changed.
- `regenerateApiKey(id)`: issues a fresh device key (invalidates the old one).
- `getByUsername(...)` / `get(id)` / `delete(id)`: with `404` on missing.

> This is where the "rules" live (uniqueness, hashing) — kept out of controllers.

### 6e. `AuthController.java` — register + login
- `@RestController @RequestMapping("/api/auth")` (public — see §5A).
- `POST /api/auth/register` → creates the account and returns **201** with a
  `LoginResponse` (`{token, user}`) so the user is immediately logged in.
- `POST /api/auth/login` → verifies credentials via the `AuthenticationManager`
  and returns a `LoginResponse`.

### 6f. `UserController.java` — self-service only (`/me`)
`@RequestMapping("/api/users")` — **no cross-user access** (isolation):
| Method & path             | Action                    | Returns          |
|---------------------------|---------------------------|------------------|
| `GET /api/users/me`       | my profile (incl. apiKey) | `UserResponse`   |
| `PUT /api/users/me`       | update my account         | `UserResponse`   |
| `DELETE /api/users/me`    | delete my account         | 204 No Content   |
| `POST /api/users/me/api-key` | rotate my device key   | `UserResponse`   |

Each handler resolves the target via `SecurityUtil.currentUserId()`.

---

## 7. The `zone` domain

Simpler than `user`: **no service layer** — the controller talks straight to the
repository (there's no non-trivial business logic).

- **`Zone.java`** — entity for `zones`: `name`, `description`, `surfaceType`,
  **`ownerId`** (the owning user — now enforced), `createdAt`.
- **`ZoneRepository.java`** — adds owner-scoped finders: `findByOwnerId`,
  `findByIdAndOwnerId`, `findByOwnerIdIsNull` (used to backfill legacy data).
- **`ZoneRequest.java`** — input DTO with validation (`name` required, size limits).
- **`ZoneController.java`** — `/api/zones`, **all scoped to the current user**:
  `list` → `findByOwnerId`; get/update/delete → `findByIdAndOwnerId` (so another
  user's zone is a `404`); `create` sets `ownerId` from the **token**, never the
  payload (no spoofing).

> Contrast with `user`: use a service when there are rules/transactions worth
> isolating; skip it when the repository is enough.

---

## 8. The `reading` domain (time-series, raw JDBC)

Readings are **high-volume** and stored in a TimescaleDB **hypertable**, so this
domain bypasses JPA and uses SQL directly for throughput and for Timescale
features like `time_bucket`.

### 8a. DTOs
- **`ReadingRequest`** (input): `zoneId` (required), `sensorId`, `temperature`
  (required), optional `time` (defaults to now if omitted).
- **`ZoneStats`** (output): one row of analytics — `bucket` (day), `zoneId`,
  `avgTemp`, `minTemp`, `maxTemp`, `movingAvg`.

### 8b. `ReadingService.java` — SQL layer
- Uses `JdbcTemplate` + `JdbcClient` (not JPA).
- **`ingest(req)`** → single `INSERT` into `surface_temperatures`.
- **`ingestBatch(list)`** → `batchUpdate` for efficient bulk inserts (used by the
  seeder and the `/batch` endpoint).
- **`dailyStats(zoneId, days)`** → the analytics query:
  - inner query: `time_bucket('1 day', time)` groups readings into daily buckets
    with `avg/min/max` per zone for the last N days;
  - outer query: a **window function** computes a 7-bucket **moving average**
    (`ROWS BETWEEN 6 PRECEDING AND CURRENT ROW`).
  - This satisfies the "trends, averages, min/max, moving averages over millions
    of rows" requirement. (Needs real TimescaleDB; `time_bucket` isn't in H2.)

### 8c. `ReadingController.java` — endpoints
| Method & path                                    | Action                    |
|--------------------------------------------------|---------------------------|
| `POST /api/readings`                             | ingest one reading → 202  |
| `POST /api/readings/batch`                        | ingest many → 202         |
| `GET /api/readings/zones/{zoneId}/daily-stats?days=30` | analytics → `List<ZoneStats>` |

Returns **202 Accepted** for ingestion (fire-and-forget streaming semantics).
**All three are owner-scoped**: `requireOwnedZone(zoneId)` (and the analytics
handler) verify via `findByIdAndOwnerId` that the zone belongs to the caller —
so a device/user can only write to, or read analytics for, its own zones.

> Note: Grafana (Tier D) queries TimescaleDB **directly** for heavy dashboards;
> `daily-stats` mirrors that math for programmatic API clients.

---

## 9. Three end-to-end flows

**A) Register a user** (`POST /api/auth/register`)
1. Security filter allows `/api/**`; CORS checked.
2. `@Valid` validates `RegisterRequest`; failures → `GlobalExceptionHandler` → 400.
3. `AuthController.register` → `UserService.register`.
4. Service checks uniqueness (→409 on dup), BCrypt-hashes password, `repo.save`.
5. Hibernate `INSERT`s into `users`; entity mapped to `UserResponse` (no hash);
   **201** returned.

**B) A sensor posts a reading** (`POST /api/readings`)
1. `@Valid ReadingRequest` (zoneId + temperature required).
2. `ReadingController.ingest` → `ReadingService.ingest`.
3. Raw `INSERT` into `surface_temperatures` (time defaults to now); **202** returned.

**C) Get analytics** (`GET /api/readings/zones/1/daily-stats?days=30`)
1. `ReadingController.dailyStats` → `ReadingService.dailyStats`.
2. Timescale `time_bucket` + window-function SQL runs; rows → `List<ZoneStats>` JSON.

---

## 10. Mini-glossary

- **Bean** — an object Spring creates and manages (and injects where needed).
- **Dependency Injection** — Spring passes collaborators via constructors
  (e.g. `UserService(UserRepository, PasswordEncoder)`).
- **Entity** — a class mapped to a DB table (JPA/Hibernate).
- **Repository** — an interface Spring implements to do DB access.
- **DTO** — Data Transfer Object; the JSON shape on the wire, separate from entities.
- **`record`** — concise immutable Java class; used for all DTOs here.
- **JPA/Hibernate** — ORM that turns objects ↔ relational rows.
- **JdbcTemplate/JdbcClient** — run raw SQL (used for the time-series table).
- **Hypertable** — TimescaleDB table auto-partitioned by time for scale.
- **`@Transactional`** — wraps a method in a DB transaction (commit/rollback).
- **Profile** — a named config set (e.g. `local`) that overrides defaults.

---

### File index
```
backend/
├─ pom.xml                     Maven build + dependencies (§1)
├─ Dockerfile                  Two-stage container build (§2)
└─ src/main/
   ├─ java/com/garden/thermal/
   │     ├─ ThermalApplication.java        Entry point (§3)
   │  ├─ config/SecurityConfig.java     Security, CORS, BCrypt, filters (§4d)
   │  ├─ config/JwtService.java         Sign/verify JWTs (§5A)
   │  ├─ config/JwtAuthFilter.java      Bearer-token auth per request (§5A)
   │  ├─ config/ApiKeyAuthFilter.java   X-Api-Key device auth per request (§5A)
   │  ├─ config/DataSeeder.java         Demo user + data on first boot (§4e)
   │  ├─ common/ApiException.java       Error type (§5a)
   │  ├─ common/GlobalExceptionHandler  Exceptions → JSON, incl. 401 (§5b)
   │  ├─ common/SecurityUtil.java       currentUserId() helper (§5A)
   │  ├─ user/…                         User+auth: AuthUser, UserDetailsService,
   │  │                                 controllers/service/DTOs (§6, §5A)
   │  ├─ zone/…                         Zone entity/repo/controller/DTO (§7)
   │  └─ reading/…                      Readings service/controller/DTOs (§8)
   └─ resources/
      ├─ application.yml                Default (Postgres) config (§4a)
      ├─ application-local.yml          Local H2 profile (§4b)
      └─ schema-h2.sql                  H2 stand-in table (§4c)
```
