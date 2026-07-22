// Frontend talks to the Spring Boot API via REST. In Docker, nginx proxies
// /api to the backend; in local dev the Python server proxies it. Either way
// we call relative /api paths. Auth is a JWT bearer token kept in localStorage.
const API_BASE = "/api";
const TOKEN_KEY = "gt_token";
const USER_KEY = "gt_user";

// Grafana runs on host port 3001 (Docker stack only).
document.getElementById("grafanaLink").href =
  `${location.protocol}//${location.hostname}:3001`;

/* ---------------- Auth token helpers ---------------- */
const getToken = () => localStorage.getItem(TOKEN_KEY);
const getUser = () => { try { return JSON.parse(localStorage.getItem(USER_KEY)); } catch { return null; } };
function setAuth(token, user) {
  localStorage.setItem(TOKEN_KEY, token);
  localStorage.setItem(USER_KEY, JSON.stringify(user));
  updateAuthUI();
}
function clearAuth() {
  localStorage.removeItem(TOKEN_KEY);
  localStorage.removeItem(USER_KEY);
  updateAuthUI();
}
const isLoggedIn = () => !!getToken();

/* ---------------- Tabs ---------------- */
document.querySelectorAll(".tab").forEach((tab) => {
  tab.addEventListener("click", () => activateTab(tab.dataset.tab));
});

function activateTab(name) {
  const tab = document.querySelector(`.tab[data-tab="${name}"]`);
  // Protected tabs require login: bounce to the login tab if not authenticated.
  if (tab && tab.dataset.auth === "true" && !isLoggedIn()) {
    return activateTab("login");
  }
  document.querySelectorAll(".tab").forEach((t) => t.classList.remove("active"));
  document.querySelectorAll(".panel").forEach((p) => p.classList.remove("active"));
  if (tab) tab.classList.add("active");
  document.getElementById("tab-" + name).classList.add("active");

  if (name === "profile") loadProfile();
  if (name === "zones" || name === "reading") loadZones();
}

function setResult(el, message, ok) {
  el.textContent = message;
  el.className = "result " + (ok ? "ok" : "err");
}

/* ---------------- API helper ---------------- */
async function api(path, options = {}) {
  const headers = { "Content-Type": "application/json", ...(options.headers || {}) };
  const token = getToken();
  if (token) headers["Authorization"] = "Bearer " + token;

  const res = await fetch(API_BASE + path, { ...options, headers });
  if (res.status === 401) {
    clearAuth();
    activateTab("login");
    throw new Error("Please log in to continue.");
  }
  const text = await res.text();
  const data = text ? JSON.parse(text) : null;
  if (!res.ok) throw new Error((data && data.message) || `Request failed (${res.status})`);
  return data;
}

/* ---------------- Auth UI ---------------- */
function updateAuthUI() {
  const user = getUser();
  const status = document.getElementById("authStatus");
  const logoutBtn = document.getElementById("logoutBtn");
  const loginTab = document.querySelector('.tab[data-tab="login"]');
  const registerTab = document.querySelector('.tab[data-tab="register"]');

  if (isLoggedIn() && user) {
    status.textContent = `Signed in as ${user.username}`;
    logoutBtn.hidden = false;
    if (loginTab) loginTab.hidden = true;
    if (registerTab) registerTab.hidden = true;
  } else {
    status.textContent = "";
    logoutBtn.hidden = true;
    if (loginTab) loginTab.hidden = false;
    if (registerTab) registerTab.hidden = false;
  }
}

document.getElementById("logoutBtn").addEventListener("click", () => {
  clearAuth();
  activateTab("login");
});

/* ---------------- Login ---------------- */
document.getElementById("loginForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const el = document.getElementById("loginResult");
  const f = new FormData(e.target);
  try {
    const res = await api("/auth/login", {
      method: "POST",
      body: JSON.stringify({ username: f.get("username"), password: f.get("password") }),
    });
    setAuth(res.token, res.user);
    setResult(el, `Welcome back, ${res.user.username}!`, true);
    e.target.reset();
    activateTab("zones");
  } catch (err) {
    setResult(el, err.message, false);
  }
});

/* ---------------- Register (auto-login) ---------------- */
document.getElementById("registerForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const el = document.getElementById("registerResult");
  const f = new FormData(e.target);
  const payload = {
    fullName: f.get("fullName"),
    username: f.get("username"),
    email: f.get("email"),
    password: f.get("password"),
  };
  try {
    const res = await api("/auth/register", { method: "POST", body: JSON.stringify(payload) });
    setAuth(res.token, res.user);           // register returns { token, user }
    setResult(el, `Welcome, ${res.user.username}! Account #${res.user.id} created.`, true);
    e.target.reset();
    activateTab("zones");
  } catch (err) {
    setResult(el, err.message, false);
  }
});

/* ---------------- My Profile ---------------- */
const profileForm = document.getElementById("profileForm");

async function loadProfile() {
  const view = document.getElementById("profileView");
  try {
    const u = await api("/users/me");
    const created = u.createdAt ? new Date(u.createdAt).toLocaleString() : "";
    view.innerHTML = `
      <div class="zone-card">
        <span class="type">#${u.id}</span>
        <h3>${u.username}</h3>
        <p>${u.fullName || ""}</p>
        <p class="meta">${u.email}<br/>${created}</p>
      </div>
      <div class="zone-card">
        <span class="type">device key</span>
        <h3>Sensor / firmware</h3>
        <p class="apikey"><code id="apiKeyValue">${u.apiKey || "(none)"}</code></p>
        <p class="meta">Use as the <strong>X-Api-Key</strong> header (or API_KEY) in your sensors/firmware.</p>
        <div class="card-actions">
          <button class="edit" id="regenKeyBtn">Regenerate</button>
        </div>
      </div>`;
    document.getElementById("regenKeyBtn").addEventListener("click", regenerateApiKey);
    profileForm.elements.email.value = u.email;
    profileForm.elements.fullName.value = u.fullName || "";
    profileForm.elements.password.value = "";
  } catch (err) {
    view.innerHTML = `<p class='result err'>${err.message}</p>`;
  }
}

async function regenerateApiKey() {
  const el = document.getElementById("profileResult");
  if (!confirm("Regenerate device API key? Existing sensors using the old key will stop working until updated.")) return;
  try {
    const updated = await api("/users/me/api-key", { method: "POST" });
    setResult(el, "New device API key generated.", true);
    const span = document.getElementById("apiKeyValue");
    if (span) span.textContent = updated.apiKey;
  } catch (err) {
    setResult(el, err.message, false);
  }
}

profileForm.addEventListener("submit", async (e) => {
  e.preventDefault();
  const el = document.getElementById("profileResult");
  const payload = {
    email: profileForm.elements.email.value || null,
    fullName: profileForm.elements.fullName.value || null,
    password: profileForm.elements.password.value || null,
  };
  try {
    const updated = await api("/users/me", { method: "PUT", body: JSON.stringify(payload) });
    setAuth(getToken(), updated);   // refresh cached user (username unchanged)
    setResult(el, "Profile updated.", true);
    loadProfile();
  } catch (err) {
    setResult(el, err.message, false);
  }
});

/* =========================================================
 * Zones (full CRUD, scoped to the logged-in user)
 * =======================================================*/
const zoneForm = document.getElementById("zoneForm");
const zoneSubmitBtn = document.getElementById("zoneSubmitBtn");
const cancelZoneEdit = document.getElementById("cancelZoneEdit");

async function loadZones() {
  const list = document.getElementById("zoneList");
  const select = document.getElementById("readingZone");
  if (!isLoggedIn()) return;
  try {
    const zones = await api("/zones");
    if (list) list.innerHTML = zones.length ? "" : "<p class='hint'>No zones yet. Add one above.</p>";
    if (select) select.innerHTML = "";
    zones.forEach((z) => {
      if (list) {
        const card = document.createElement("div");
        card.className = "zone-card";
        card.innerHTML = `
          <span class="type">${z.surfaceType || "zone"}</span>
          <h3>${z.name}</h3>
          <p>${z.description || ""}</p>
          <div class="card-actions">
            <button class="edit">Edit</button>
            <button class="del">Delete</button>
          </div>`;
        card.querySelector(".edit").addEventListener("click", () => startZoneEdit(z));
        card.querySelector(".del").addEventListener("click", async () => {
          if (!confirm(`Delete zone "${z.name}"?`)) return;
          await api(`/zones/${z.id}`, { method: "DELETE" });
          loadZones();
        });
        list.appendChild(card);
      }
      if (select) {
        const opt = document.createElement("option");
        opt.value = z.id;
        opt.textContent = z.name;
        select.appendChild(opt);
      }
    });
  } catch (err) {
    if (list) list.innerHTML = `<p class='result err'>${err.message}</p>`;
  }
}

function startZoneEdit(z) {
  zoneForm.elements.id.value = z.id;
  zoneForm.elements.name.value = z.name;
  zoneForm.elements.surfaceType.value = z.surfaceType || "";
  zoneForm.elements.description.value = z.description || "";
  zoneSubmitBtn.textContent = "Update zone";
  cancelZoneEdit.hidden = false;
  zoneForm.scrollIntoView({ behavior: "smooth", block: "nearest" });
}

function resetZoneForm() {
  zoneForm.reset();
  zoneForm.elements.id.value = "";
  zoneSubmitBtn.textContent = "Add zone";
  cancelZoneEdit.hidden = true;
}

cancelZoneEdit.addEventListener("click", resetZoneForm);

zoneForm.addEventListener("submit", async (e) => {
  e.preventDefault();
  const el = document.getElementById("zoneResult");
  const id = zoneForm.elements.id.value;
  const payload = {
    name: zoneForm.elements.name.value,
    surfaceType: zoneForm.elements.surfaceType.value,
    description: zoneForm.elements.description.value,
  };
  try {
    if (id) {
      await api(`/zones/${id}`, { method: "PUT", body: JSON.stringify(payload) });
      setResult(el, "Zone updated.", true);
    } else {
      await api("/zones", { method: "POST", body: JSON.stringify(payload) });
      setResult(el, "Zone created.", true);
    }
    resetZoneForm();
    loadZones();
  } catch (err) {
    setResult(el, err.message, false);
  }
});

/* =========================================================
 * Readings (create)
 * =======================================================*/
document.getElementById("readingForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const el = document.getElementById("readingResult");
  const f = new FormData(e.target);
  try {
    await api("/readings", {
      method: "POST",
      body: JSON.stringify({
        zoneId: Number(f.get("zoneId")),
        temperature: Number(f.get("temperature")),
        sensorId: f.get("sensorId") || null,
      }),
    });
    setResult(el, "Reading accepted and streaming to the database.", true);
    e.target.reset();
  } catch (err) {
    setResult(el, err.message, false);
  }
});

/* ---------------- Boot ---------------- */
updateAuthUI();
activateTab(isLoggedIn() ? "zones" : "login");
