# Frontend Code Walkthrough (Step by Step)

A guided tour of the **`frontend/` component** — Tier A, the browser app users
interact with. It's a deliberately simple **vanilla HTML/CSS/JS** app (no React,
no build step) that talks to the Spring Boot backend over REST.

| File                 | Purpose                                                      |
|----------------------|--------------------------------------------------------------|
| `public/index.html`  | Page structure: tabs, forms, containers                      |
| `public/styles.css`  | All styling (theme, cards, tabs, result banners)             |
| `public/app.js`      | All behavior: tab switching, API calls, CRUD                 |
| `serve_local.py`     | Dev server: serves `public/` + proxies `/api` (no Docker)    |
| `nginx.conf`         | Production web server config (serve files + proxy `/api`)    |
| `Dockerfile`         | Packages `public/` behind nginx                              |

---

## 0. The big picture

```
Browser (index.html + app.js)
   │  fetch("/api/...")            ← always RELATIVE, never a full host
   ▼
/api proxy  ──▶  Spring Boot backend (:8080)
   ▲
   ├─ local dev:  serve_local.py forwards /api → backend
   └─ production: nginx forwards /api → backend service
```

The single most important design idea: **the JS only ever calls relative
`/api/...` URLs.** Something in front (the Python dev server or nginx) forwards
those to the backend. This avoids CORS entirely and makes the same code work in
both dev and production unchanged.

---

## 1. `public/index.html` — the structure

Plain semantic HTML. Key parts, in order:

- **`<header class="topbar">`** — brand + a "Open Grafana Dashboards" link whose
  URL is filled in by JS (it depends on the current host).
- **`<section class="hero">`** — intro text and a **legend** showing the three
  thresholds (blue < 10°C, green 10–28°C, red > 28°C) that match Grafana.
- **`<nav class="tabs">`** — four tab buttons, each with a `data-tab` attribute
  (`register`, `users`, `zones`, `reading`). This attribute is how JS knows which
  panel to show.
- **Four `<section class="panel">`** blocks, one per tab:
  1. `#tab-register` — the `registerForm` (fullName, username, email, password).
  2. `#tab-users` — a hidden `userEditForm` (for editing) + a `userList` grid.
  3. `#tab-zones` — the `zoneForm` (doubles as create **and** edit via a hidden
     `id` field) + a `zoneList` grid.
  4. `#tab-reading` — the `readingForm` (zone dropdown, temperature, sensorId).
- **`<script src="app.js">`** at the end so the DOM exists before JS runs.

> Notice the forms use native HTML validation too (`required`, `minlength`,
> `type="email"`) — a first line of defense before the request is even sent.

---

## 2. `public/styles.css` — the look

Not logic, but worth knowing what it provides:
- The green garden theme, layout, the tab/panel system, `.zone-card` styling,
  and the `.result.ok` / `.result.err` banner colors.
- **`[hidden] { display: none !important; }`** — this one rule makes the HTML
  `hidden` attribute reliably hide the edit forms (it was added to fix an
  edit-form-always-visible bug).

You rarely need to touch this to understand behavior; it's purely presentational.

---

## 3. `public/app.js` — the behavior (the main file)

Read this in five sections.

### 3a. Setup & the `api()` helper
```js
const API_BASE = "/api";
async function api(path, options = {}) {
  const res = await fetch(API_BASE + path, {
    headers: { "Content-Type": "application/json" }, ...options });
  const text = await res.text();
  const data = text ? JSON.parse(text) : null;
  if (!res.ok) throw new Error((data && data.message) || `Request failed (${res.status})`);
  return data;
}
```
- One tiny wrapper around `fetch` used by **every** call.
- Sends JSON, parses JSON, and **throws** on non-2xx using the backend's
  `{message}` error body (from `GlobalExceptionHandler`) — so callers can just
  `try/catch` and show `err.message`.
- The Grafana link href is also set here from `location.hostname` + port 3001.

### 3b. Tabs
A click listener on `.tab` buttons toggles the `active` class on the button and
the matching `#tab-<name>` panel, and **lazily loads data** for the tab:
- opening **Users** → `loadUsers()`
- opening **Zones** or **Send Reading** → `loadZones()` (the reading tab needs the
  zone dropdown populated).

### 3c. Users (Read / Update / Delete)
- **`loadUsers()`** → `GET /users`, renders a card per user with Edit/Delete
  buttons. Delete calls `DELETE /users/{id}` after a `confirm()`.
- **`startUserEdit(u)`** → reveals the hidden `userEditForm`, prefills it, and
  scrolls to it.
- **form submit** → builds a partial payload (`email/fullName/password`, any left
  blank become `null`) and sends `PUT /users/{id}`. Matches the backend's
  `UpdateUserRequest` (only non-null fields applied).
- (Create is handled on the Register tab, below.)

### 3d. Register (Create user)
`registerForm` submit → collect fields via `FormData` → `POST /auth/register` →
show a welcome banner and reset the form. Errors (e.g. duplicate username → 409)
surface via the thrown `err.message`.

### 3e. Zones (full CRUD) and Readings
- **`loadZones()`** → `GET /zones`; renders zone cards **and** fills the reading
  tab's `<select>` dropdown in the same pass.
- The **`zoneForm` is dual-purpose**: a hidden `id` field decides the action —
  empty ⇒ `POST /zones` (create), present ⇒ `PUT /zones/{id}` (update). Helpers
  `startZoneEdit` / `resetZoneForm` flip the submit button label and Cancel button.
- **`readingForm`** submit → `POST /readings` with `zoneId`, `temperature`,
  optional `sensorId` (numbers coerced with `Number(...)`). Mirrors the backend's
  `ReadingRequest`.
- At the very end, `loadZones()` is called once on page load so the dropdown is
  ready immediately.

> Everything here is thin: gather form input → call `api()` → show a result. The
> real rules live in the backend.

---

## 4. `serve_local.py` — the dev server (no Docker)

A ~100-line pure-standard-library server used when running locally.

- Serves static files from `public/` (`SimpleHTTPRequestHandler` with `directory`).
- **`_proxy(method)`** forwards any request starting with `/api/` to the backend
  (default `http://localhost:8080`), copying body + key headers, and relaying the
  response/status back — including `HTTPError` bodies (so a 409 still shows its
  message) and a friendly **502** if the backend is down.
- Overrides `do_GET/do_POST/do_PUT/do_DELETE` to route `/api/*` to the proxy and
  everything else to static file serving.
- **`end_headers()`** adds `Cache-Control: no-store` so edits show up on a normal
  refresh (no hard-refresh needed) — a dev-only convenience.

Run it: `python serve_local.py --port 3000 --backend http://localhost:8080`.

---

## 5. `nginx.conf` + `Dockerfile` — production packaging

**`nginx.conf`** does in production what `serve_local.py` does in dev:
```nginx
location /api/ { proxy_pass http://backend:8080; ... }   # forward API calls
location /     { try_files $uri $uri/ /index.html; }      # serve the SPA
```
- `proxy_pass http://backend:8080` targets the backend by **service name**
  (`backend`) — works in Docker Compose and in Kubernetes (where the backend
  Service is also named `backend`).

**`Dockerfile`**:
```dockerfile
FROM nginx:1.27-alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY public /usr/share/nginx/html
```
A tiny static image: the nginx config + the `public/` folder. No build step
because there's no framework to compile.

---

## 6. Two end-to-end flows

**Register** (Register tab):
1. Browser form → `api("/auth/register", POST)`.
2. Proxy (Python/nginx) forwards to backend `/api/auth/register`.
3. Backend validates, saves, returns 201 + `UserResponse`.
4. `app.js` shows "Welcome, <username>!".

**Add a zone then send a reading**:
1. Zones tab: submit `zoneForm` (no id) → `POST /zones` → `loadZones()` refreshes
   cards **and** the dropdown.
2. Send Reading tab: pick the zone, enter a temp → `POST /readings` → backend
   inserts into `surface_temperatures`; Grafana shows it within ~1 min.

---

## 7. Mini-glossary

- **Relative URL** — `/api/...` (no host); resolved against the current origin,
  so the proxy can forward it.
- **Reverse proxy** — a server that forwards certain requests to another server
  (here `/api` → backend); avoids CORS.
- **CORS** — browser rule blocking cross-origin calls; sidestepped by the proxy.
- **`fetch` / `async`/`await`** — the browser HTTP API and async syntax.
- **`FormData`** — reads all named inputs from a `<form>`.
- **SPA fallback** — `try_files ... /index.html` serves the app for unknown paths.

### File index
```
frontend/
├─ public/index.html   Page structure (tabs, forms)        (§1)
├─ public/styles.css   Styling                              (§2)
├─ public/app.js       Behavior: tabs, api(), CRUD          (§3)
├─ serve_local.py      Dev server + /api proxy              (§4)
├─ nginx.conf          Prod serve + /api proxy              (§5)
└─ Dockerfile          nginx image with public/             (§5)
```
