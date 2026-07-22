# Tools Folder Walkthrough (Step by Step)

A guided tour of the **`tools/` folder**. Unlike the other components, this is
**not part of the deployed application** — it's a **local-development scratch
area**: a downloaded build tool plus log files captured while running the stack
on your machine without Docker.

> Nothing here ships to AWS/Kubernetes. None of it is referenced by the backend,
> frontend, sensors, grafana, or db images. It's safe to delete and regenerate.

| Item                     | What it is                                              |
|--------------------------|---------------------------------------------------------|
| `apache-maven-3.9.9/`    | A full Apache Maven install (the Java build tool)       |
| `maven.zip`              | The downloaded Maven archive it was extracted from      |
| `maven-dl.log`           | Log of downloading Maven                                |
| `build.log`              | Output of building the backend jar (`mvn package`)      |
| `backend.log`            | Spring Boot backend runtime log (local `local` profile) |
| `frontend.log`           | `serve_local.py` request log                            |
| `sensors.log`            | `simulate_sensors.py` output                            |
| `pio-build.log`          | PlatformIO firmware build log                           |

---

## 0. Why this folder exists

The machine didn't have **Maven** (the tool that compiles/packages the Java
backend) installed globally. Rather than change system settings, Maven was
downloaded into `tools/` and used from there. The `*.log` files are just captured
console output from starting each piece locally, kept so you can look back at what
happened (startup, ports, errors).

```
tools/
├─ apache-maven-3.9.9/   ← the build tool (used to run `mvn` for the backend)
├─ maven.zip             ← what it was unzipped from
└─ *.log                 ← console output from local runs
```

---

## 1. `apache-maven-3.9.9/` — the build tool

A standard, unmodified Apache Maven 3.9.9 distribution. The only parts that matter:
- **`bin/mvn` / `bin/mvn.cmd`** — the launcher you invoke to build the backend.
- **`conf/settings.xml`** — Maven's global settings (repositories, mirrors).
- `lib/`, `boot/` — Maven's own Java libraries (third-party; ignore).

It was used roughly like:
```powershell
tools\apache-maven-3.9.9\bin\mvn.cmd -f backend\pom.xml clean package
```
which produced `backend/target/thermal-backend-1.0.0.jar`.

> This is third-party software, not project code. In CI it's irrelevant — the
> GitHub Actions backend pipeline uses `actions/setup-java` with a managed Maven.

---

## 2. The log files (evidence of local runs)

These are **outputs**, not inputs — reading them tells you what happened.

- **`maven-dl.log`** — the download of Maven (switched to the Apache archive after
  a CDN 404). Confirms the tool was fetched successfully.
- **`build.log`** — the backend Maven build; look here if `mvn package` fails.
- **`backend.log`** — the running backend. Useful lines you'll see:
  - the active profile (`"local"`),
  - the H2 datasource + `H2 console available at '/h2-console'`,
  - `Tomcat started on port 8085`,
  - `Started ThermalApplication in ... seconds`,
  - `DataSeeder : Seed skipped: zones already present.`
- **`frontend.log`** — each request served/proxied by `serve_local.py`.
- **`sensors.log`** — per-cycle output from the sensor simulator.
- **`pio-build.log`** — the PlatformIO build of the ESP32 firmware (long; lots of
  toolchain/library downloads).

> Tip: when something "won't start" locally, these logs are the first place to
> look — the port in use, the DB URL, and stack traces all show up here.

---

## 3. Should any of this be committed?

Generally **no**. It's local, machine-specific, and regenerable:
- The Maven install + `maven.zip` are large binaries.
- The `*.log` files are transient run output.

A reasonable cleanup is to add `tools/` (or at least `tools/*.log`,
`tools/*.zip`, `tools/apache-maven-*/`) to `.gitignore`. Want me to do that?

---

## 4. Mini-glossary

- **Maven** — the build tool for Java that resolves dependencies and produces the
  runnable `.jar` (driven by `backend/pom.xml`).
- **`mvn package`** — compile + test + bundle into a jar.
- **`local` profile** — the backend config that uses file-based H2 (no Postgres).
- **PlatformIO** — the build system for the ESP32 firmware.
- **Artifact** — a generated file (jar, log, zip) — output, not source.

### File index
```
tools/
├─ apache-maven-3.9.9/   Downloaded Maven build tool (third-party)  (§1)
├─ maven.zip             Maven archive                              (§1)
└─ *.log                 Local run logs (backend/frontend/…)        (§2)
```
