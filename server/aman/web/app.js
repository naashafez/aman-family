/* AMAN FAMILY - parent web dashboard. No build step, no third-party code.
   All user-controlled text is inserted with textContent (never innerHTML). */
"use strict";

const API = "/v1";
const store = {
  get token() { return localStorage.getItem("aman.token"); },
  set token(v) { v ? localStorage.setItem("aman.token", v) : localStorage.removeItem("aman.token"); },
  get lang() { return localStorage.getItem("aman.lang") || (navigator.language || "ar").slice(0, 2); },
  set lang(v) { localStorage.setItem("aman.lang", v); },
};
let LANG = ["ar", "en", "tr", "es", "fr", "ru"].includes(store.lang) ? store.lang : "ar";

function t(key, vars) {
  let s = (I18N[LANG] && I18N[LANG][key]) || I18N.en[key] || key;
  if (vars) for (const k in vars) s = s.split("{" + k + "}").join(String(vars[k]));
  return s;
}

function applyLang() {
  document.documentElement.lang = LANG;
  document.documentElement.dir = LANG === "ar" ? "rtl" : "ltr";
  document.title = t("app_name");
}

/* ------------------------------------------------------------ DOM helper -- */
function h(tag, attrs, ...kids) {
  const el = document.createElement(tag);
  if (attrs) {
    for (const [k, v] of Object.entries(attrs)) {
      if (v === undefined || v === null || v === false) continue;
      if (k.startsWith("on")) el.addEventListener(k.slice(2), v);
      else if (k === "class") el.className = v;
      else if (k === "style") el.setAttribute("style", v);
      else if (k in el && k !== "list") el[k] = v;
      else el.setAttribute(k, v === true ? "" : v);
    }
  }
  for (const kid of kids.flat(Infinity)) {
    if (kid === null || kid === undefined || kid === false) continue;
    el.append(kid instanceof Node ? kid : document.createTextNode(String(kid)));
  }
  return el;
}

function toast(msg) {
  const el = document.getElementById("toast");
  el.textContent = msg;
  el.classList.add("show");
  clearTimeout(toast._t);
  toast._t = setTimeout(() => el.classList.remove("show"), 2600);
}

/* ------------------------------------------------------------------- API -- */
class ApiError extends Error {
  constructor(status, code) { super(code); this.status = status; this.code = code; }
}

async function api(method, path, body) {
  const headers = { "Accept": "application/json" };
  if (store.token) headers.Authorization = "Bearer " + store.token;
  if (body !== undefined) headers["Content-Type"] = "application/json";
  let res;
  try {
    res = await fetch(API + path, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) });
  } catch (e) {
    throw new ApiError(0, "network");
  }
  if (res.status === 401 && path !== "/auth/login") {
    store.token = null;
    location.hash = "#/login";
    throw new ApiError(401, "unauthorized");
  }
  if (res.status === 204) return null;
  let data = null;
  try { data = await res.json(); } catch (e) { /* empty */ }
  if (!res.ok) throw new ApiError(res.status, (data && data.detail) || "error");
  return data;
}

function errText(e) {
  const code = e && e.code ? e.code : "error";
  const key = "err_" + code;
  return I18N.en[key] ? t(key) : t("err_error");
}

/* Run an action, show errors as a toast. */
async function act(fn, okMsg) {
  try {
    const r = await fn();
    if (okMsg) toast(okMsg);
    return r;
  } catch (e) {
    if (e.status !== 401) toast(errText(e));
    throw e;
  }
}

/* -------------------------------------------------------------- formats -- */
function fmtMin(m) {
  if (m === null || m === undefined) return t("unlimited");
  m = Math.round(m);
  const hh = Math.floor(m / 60), mm = m % 60;
  if (!hh) return t("min_n", { n: mm });
  return mm ? t("h_m", { h: hh, m: mm }) : t("h_n", { n: hh });
}
const locale = () => ({ ar: "ar", tr: "tr-TR", en: "en-GB", es: "es-ES", fr: "fr-FR", ru: "ru-RU" })[LANG];
function fmtTime(ts) {
  if (!ts) return "—";
  return new Date(ts * 1000).toLocaleString(locale(), { dateStyle: "medium", timeStyle: "short" });
}
function fmtDay(day) {
  const d = new Date(day + "T12:00:00");
  return d.toLocaleDateString(locale(), { weekday: "short", day: "numeric" });
}
function ago(ts) {
  if (!ts) return t("never");
  const s = Math.max(0, Date.now() / 1000 - ts);
  if (s < 90) return t("just_now");
  if (s < 3600) return t("min_ago", { n: Math.round(s / 60) });
  if (s < 86400) return t("h_ago", { n: Math.round(s / 3600) });
  return fmtTime(ts);
}
const WEEKDAYS = () => t("weekdays").split(","); // ISO order Mon..Sun

/* --------------------------------------------------------------- layout -- */
const root = () => document.getElementById("app");
let ME = null;

function shell(active, ...content) {
  const nav = [["home", "#/"], ["messages", "#/chat"], ["location", "#/map"], ["report", "#/report"], ["requests", "#/requests"], ["notifications", "#/notifications"], ["support", "#/support"], ["settings", "#/settings"]];
  return h("div", null,
    h("header", null,
      h("div", { class: "brand", onclick: () => go("#/") }, h("img", { src: "icon.svg", alt: "" }), t("app_name")),
      h("nav", null, nav.map(([k, href]) =>
        h("button", { class: "ghost" + (active === k ? " on" : ""), onclick: () => go(href), "data-nav": k }, t("nav_" + k)))),
      h("div", { class: "sp" }),
      langPicker()),
    h("main", null, content));
}

function langPicker() {
  return h("select", { "aria-label": t("language"), onchange: e => setLang(e.target.value) },
    [["ar", "العربية"], ["en", "English"], ["tr", "Türkçe"], ["es", "Español"], ["fr", "Français"], ["ru", "Русский"]].map(([v, n]) => h("option", { value: v, selected: v === LANG }, n)));
}

function setLang(v) {
  LANG = v;
  store.lang = v;
  applyLang();
  if (store.token) api("PATCH", "/me", { locale: v }).catch(() => {});
  route();
}

function go(hash) {
  if (location.hash === hash) route(); else location.hash = hash;
}

function loading() { return h("p", { class: "muted" }, t("loading")); }

function render(node) {
  const r = root();
  r.replaceChildren(node);
  window.scrollTo(0, 0);
}

function modal(title, body, actions) {
  const d = h("dialog", null, h("h2", null, title), body, h("div", { class: "row", style: "justify-content:flex-end;margin-top:16px" }, actions(() => { d.close(); d.remove(); })));
  document.body.append(d);
  d.addEventListener("close", () => d.remove());
  d.showModal();
  return d;
}

function confirmBox(msg, danger) {
  return new Promise(resolve => {
    modal(t("confirm"), h("p", null, msg), close => [
      h("button", { onclick: () => { close(); resolve(false); } }, t("cancel")),
      h("button", { class: danger ? "bad" : "pri", onclick: () => { close(); resolve(true); } }, t("ok")),
    ]);
  });
}

function prompt2(title, fields, submitLabel) {
  // fields: [{name, label, type, value, min, max, options}]
  return new Promise(resolve => {
    const inputs = {};
    const form = h("form", null, fields.map(f => {
      let input;
      if (f.options) {
        input = h("select", { name: f.name }, f.options.map(([v, n]) => h("option", { value: v, selected: v === f.value }, n)));
      } else {
        input = h("input", { name: f.name, type: f.type || "text", value: f.value ?? "", min: f.min, max: f.max, required: f.required !== false, maxLength: f.maxLength });
      }
      inputs[f.name] = input;
      return h("label", { class: "f" }, f.label, input);
    }));
    const d = modal(title, form, close => [
      h("button", { type: "button", onclick: () => { close(); resolve(null); } }, t("cancel")),
      h("button", { class: "pri", type: "button", onclick: () => form.requestSubmit() }, submitLabel || t("save")),
    ]);
    form.addEventListener("submit", e => {
      e.preventDefault();
      if (!form.reportValidity()) return;
      const out = {};
      for (const [k, el] of Object.entries(inputs)) out[k] = el.type === "number" ? (el.value === "" ? null : Number(el.value)) : el.value.trim();
      d.close();
      resolve(out);
    });
    const first = Object.values(inputs)[0];
    if (first) first.focus();
  });
}

/* ---------------------------------------------------------------- auth -- */
function viewAuth(mode) {
  const isReg = mode === "register";
  const err = h("div", { class: "err" });
  const f = {
    name: h("input", { name: "name", required: true, maxLength: 80, autocomplete: "name" }),
    family: h("input", { name: "family", maxLength: 80 }),
    email: h("input", { name: "email", type: "email", required: true, autocomplete: "email" }),
    password: h("input", { name: "password", type: "password", required: true, minLength: isReg ? 8 : 1, autocomplete: isReg ? "new-password" : "current-password" }),
  };
  const btn = h("button", { class: "pri", type: "submit" }, isReg ? t("register") : t("login"));
  const form = h("form", { class: "card" },
    h("h1", null, isReg ? t("create_account") : t("welcome_back")),
    isReg && h("label", { class: "f" }, t("your_name"), f.name),
    isReg && h("label", { class: "f" }, t("family_name"), f.family),
    h("label", { class: "f" }, t("email"), f.email),
    h("label", { class: "f" }, t("password"), f.password),
    isReg && h("p", { class: "muted" }, t("password_hint")),
    err,
    h("div", { class: "row between" }, btn,
      h("a", { href: isReg ? "#/login" : "#/register" }, isReg ? t("have_account") : t("no_account"))),
    h("p", { class: "muted" }, t("privacy_note")));
  form.addEventListener("submit", async e => {
    e.preventDefault();
    err.textContent = "";
    btn.disabled = true;
    try {
      const body = isReg
        ? { email: f.email.value.trim(), password: f.password.value, name: f.name.value.trim(), family_name: f.family.value.trim(), locale: LANG }
        : { email: f.email.value.trim(), password: f.password.value };
      const r = await api("POST", isReg ? "/auth/register" : "/auth/login", body);
      store.token = r.token;
      if (r.account.locale && r.account.locale !== LANG && !isReg) { LANG = r.account.locale; store.lang = LANG; applyLang(); }
      go("#/");
    } catch (ex) {
      err.textContent = errText(ex);
    } finally {
      btn.disabled = false;
    }
  });
  render(h("div", { class: "auth" },
    h("div", { class: "row between", style: "margin-bottom:12px" },
      h("div", { class: "row", style: "font-weight:700;color:var(--pri)" }, h("img", { src: "icon.svg", alt: "", width: 32, height: 32 }), t("app_name")),
      langPicker()),
    form));
}

/* ---------------------------------------------------------------- home -- */
async function viewHome() {
  render(shell("home", loading()));
  const fam = await api("GET", "/family");
  const cards = fam.children.map(childCard);
  const protectedN = fam.children.filter(c => c.devices.length && c.devices.every(d => !d.health || (d.health.accessibility && d.health.usage_access))).length;
  render(shell("home",
    h("div", { class: "hero" },
      h("div", { class: "row between" },
        h("div", null,
          h("h1", null, fam.name || t("my_family")),
          h("div", null, fam.children.length ? t("children_protected", { n: protectedN, total: fam.children.length }) : t("no_children"))),
        h("button", { class: "pri", onclick: addChild, "data-test": "add-child" }, "+ " + t("add_child")))),
    !fam.has_pin && h("div", { class: "card", style: "border-color:var(--warn)" },
      h("div", { class: "row between" }, h("span", null, t("pin_missing")), h("button", { onclick: () => go("#/settings") }, t("set_pin")))),
    fam.unread_alerts > 0 && h("div", { class: "card" },
      h("div", { class: "row between" }, h("span", null, t("unread_alerts", { n: fam.unread_alerts })), h("button", { onclick: () => go("#/notifications") }, t("view")))),
    cards.length ? h("div", { class: "grid" }, cards)
      : h("div", { class: "card" }, h("h2", null, t("no_children")), h("p", { class: "muted" }, t("no_children_hint")))));
}

const AVATAR_EMOJI = { star: "⭐", rocket: "🚀", cat: "🐱", lion: "🦁", flower: "🌸", ball: "⚽", book: "📘", rainbow: "🌈", panda: "🐼", car: "🚗" };
const photoCache = new Map();

/* The child's photo (fetched with the parent's login, kept per version), or the emoji / initial. */
function photoEl(c, size) {
  const el = h("span", { class: "ph", style: `width:${size}px;height:${size}px;font-size:${Math.round(size * 0.45)}px`, "data-photo": c.id },
    AVATAR_EMOJI[c.avatar] || (c.name || "?").slice(0, 1).toUpperCase());
  if (c.photo > 0) {
    const key = c.id + "_" + c.photo;
    const show = url => { el.textContent = ""; el.append(h("img", { src: url, alt: c.name || "" })); };
    if (photoCache.has(key)) show(photoCache.get(key));
    else fetch(API + "/children/" + c.id + "/photo", { headers: { Authorization: "Bearer " + store.token } })
      .then(r => r.ok ? r.blob() : null).then(b => { if (b) { const u = URL.createObjectURL(b); photoCache.set(key, u); show(u); } })
      .catch(() => {});
  }
  return el;
}

/* Pick a picture, crop it to a square on this computer, and upload a small JPEG. */
function changePhoto(c) {
  const input = h("input", { type: "file", accept: "image/*", hidden: true });
  input.addEventListener("change", async () => {
    const f = input.files[0];
    if (!f) return;
    try {
      const bmp = await createImageBitmap(f);
      const side = Math.min(bmp.width, bmp.height);
      const cv = h("canvas", { width: 512, height: 512 });
      cv.getContext("2d").drawImage(bmp, (bmp.width - side) / 2, (bmp.height - side) / 2, side, side, 0, 0, 512, 512);
      const blob = await new Promise(r => cv.toBlob(r, "image/jpeg", 0.86));
      const res = await fetch(API + "/children/" + c.id + "/photo", { method: "PUT",
        headers: { Authorization: "Bearer " + store.token, "Content-Type": "image/jpeg" }, body: blob });
      if (!res.ok) throw new ApiError(res.status, "error");
      toast(t("photo_saved"));
      route();
    } catch (e) { toast(errText(e)); }
  });
  document.body.append(input);
  input.click();
  setTimeout(() => input.remove(), 60000);
}

function quickActions(c) {
  return h("div", { class: "qa-row" },
    h("button", { class: "qa", onclick: () => go("#/chat/child:" + c.id), "data-chat-start": "" },
      h("i", { style: "background:var(--grad)" }, "💬"), t("chat_message")),
    h("button", { class: "qa", onclick: () => Call.start(c.id, c.name, false), "data-call-start": "voice" },
      h("i", { style: "background:var(--grad-fresh)" }, "📞"), t("call_voice")),
    h("button", { class: "qa", onclick: () => Call.start(c.id, c.name, true), "data-call-start": "video" },
      h("i", { style: "background:var(--grad-cool)" }, "🎥"), t("call_video")),
    h("button", { class: "qa", onclick: () => go("#/map/" + c.id), "data-loc-start": "" },
      h("i", { style: "background:var(--grad-warm)" }, "📍"), t("loc_location")),
    // the child's phone asks them first and shows the whole time that it is shared
    h("button", { class: "qa", onclick: () => Call.start(c.id, c.name, false, "listen"), "data-call-start": "listen" },
      h("i", { style: "background:var(--grad-fresh)" }, "👂"), t("ask_listen")),
    h("button", { class: "qa", onclick: () => Call.start(c.id, c.name, true, "watch"), "data-call-start": "watch" },
      h("i", { style: "background:var(--grad-cool)" }, "📷"), t("ask_watch")));
}

function childCard(c) {
  const used = c.today.used_minutes, limit = c.today.limit_minutes, bonus = c.today.bonus_minutes;
  const total = limit === null || limit === undefined ? null : limit + bonus;
  const pct = total ? Math.min(100, Math.round(used / Math.max(1, total) * 100)) : 0;
  const online = c.devices.some(d => d.last_seen && Date.now() / 1000 - d.last_seen < 3600);
  return h("div", { class: "card child-card", "data-child": c.id },
    h("div", { class: "row", style: "cursor:pointer", onclick: () => go("#/child/" + c.id) },
      photoEl(c, 56),
      h("div", { style: "flex:1;min-width:0" },
        h("h2", { style: "margin:0" }, c.name),
        h("div", { class: "row", style: "gap:6px;margin-top:4px" },
          c.locked ? h("span", { class: "pill bad" }, t("locked")) : h("span", { class: "pill" }, t("points_n", { n: c.points })),
          (c.pending_apps || []).length ? h("span", { class: "pill warn", "data-waiting": c.id }, "📲 " + t("apps_waiting_n", { n: c.pending_apps.length })) : null,
          h("span", { class: "muted" }, h("span", { class: "dot" + (online ? "" : " off") }),
            c.devices.length ? t("devices_n", { n: c.devices.length }) : t("no_devices")))),
      h("div", { style: "text-align:end" }, h("div", { class: "big" }, fmtMin(used)),
        h("div", { class: "muted" }, total === null ? t("no_daily_limit") : t("of_limit", { limit: fmtMin(total) })))),
    total !== null && h("div", { class: "bar" + (used >= total ? " over" : "") }, h("i", { style: "width:" + pct + "%" })),
    c.pending_requests > 0 && h("p", null, h("span", { class: "pill warn" }, t("pending_n", { n: c.pending_requests }))),
    quickActions(c),
    h("div", { class: "card-actions" },
      h("button", { class: "pri", onclick: () => go("#/child/" + c.id) }, t("manage")),
      lockButton(c),
      h("button", { onclick: () => bonusDialog(c.id), title: t("give_time") }, "+ " + t("extra_time_short"))));
}

async function addChild() {
  const r = await prompt2(t("add_child"), [
    { name: "name", label: t("child_name"), maxLength: 60 },
    { name: "birth_year", label: t("birth_year"), type: "number", min: 1990, max: 2100, required: false },
  ], t("add"));
  if (!r) return;
  const c = await act(() => api("POST", "/children", { name: r.name, birth_year: r.birth_year || null }), t("saved"));
  go("#/child/" + c.id + "/devices");
}

/* Lock or open the child's devices: all of them, or one phone or computer only. */
async function lockDialog(c) {
  const now = Date.now() / 1000;
  const devLocked = d => (d.lock_until || 0) > now;
  const fields = [];
  if ((c.devices || []).length > 1) fields.push({
    name: "device", label: t("lock_which"), value: "",
    options: [["", t("lock_all_devices")], ...c.devices.map(d => [d.id, d.name + (devLocked(d) || c.locked_all ? " 🔒" : "")])],
  });
  fields.push({
    name: "minutes", label: t("lock_for"), value: "60",
    options: [...(c.locked ? [["0", "🔓 " + t("unlock")]] : []),
      ["15", fmtMin(15)], ["30", fmtMin(30)], ["60", fmtMin(60)], ["120", fmtMin(120)], ["240", fmtMin(240)], ["1440", t("until_tomorrow")]],
  }, {
    name: "mode", label: t("lock_mode"), value: "full",
    options: [["full", t("lock_mode_full")], ["apps", t("lock_mode_apps")]],
  });
  const r = await prompt2(t("lock_now"), fields, t("ok"));
  if (r) await lockChild(c.id, Number(r.minutes), r.mode === "full", r.device || null);
}

function lockButton(c) {
  // one device: the button locks or opens it; several: a dialog asks which
  if (c.locked && (c.devices || []).length <= 1) return h("button", { onclick: () => lockChild(c.id, 0) }, t("unlock"));
  return h("button", { onclick: () => lockDialog(c), "data-lock": c.id }, c.locked ? "🔒 " + t("lock_change") : t("lock_now"));
}

async function lockChild(cid, minutes, full = false, deviceId = null) {
  const body = { minutes, full };
  if (deviceId) body.device_id = deviceId;
  await act(() => api("POST", `/children/${cid}/lock`, body), minutes ? t("locked_ok") : t("unlocked_ok"));
  route();
}

async function bonusDialog(cid) {
  const r = await prompt2(t("give_time"), [{ name: "minutes", label: t("minutes"), type: "number", value: 15, min: 1, max: 600 }], t("give"));
  if (!r) return;
  await act(() => api("POST", `/children/${cid}/bonus`, { minutes: r.minutes }), t("saved"));
  route();
}

/* --------------------------------------------------------- child detail -- */
const TABS = ["overview", "usage", "time", "apps", "web", "tasks", "devices"];

async function viewChild(cid, tab) {
  tab = TABS.includes(tab) ? tab : "overview";
  render(shell("home", loading()));
  const c = await api("GET", "/children/" + cid);
  const body = h("div");
  render(shell("home",
    h("div", { class: "hero" },
      h("div", { class: "row" },
        h("button", { class: "ph-edit", title: t("choose_photo"), "aria-label": t("choose_photo"), onclick: () => changePhoto(c), "data-photo-edit": "" },
          photoEl(c, 76), h("b", null, "📷")),
        h("div", { style: "flex:1;min-width:0" },
          h("h1", null, c.name),
          h("div", null, c.today.limit_minutes === null || c.today.limit_minutes === undefined ? t("no_daily_limit")
            : fmtMin(c.today.used_minutes) + " · " + t("of_limit", { limit: fmtMin(c.today.limit_minutes + c.today.bonus_minutes) }))),
        h("div", { class: "row" },
          lockButton(c),
          h("button", { onclick: () => bonusDialog(cid) }, t("give_time")),
          // a lost phone, or a child who does not answer: it rings loudly for a minute, even on silent
          h("button", { "data-find": cid, title: t("find_phone_help"), onclick: async () => {
            const r = await act(() => api("POST", `/children/${cid}/find`, {}));
            if (r) toast(r.devices ? t("find_sent") : t("find_offline"));
          } }, "🔔 " + t("find_short")),
          c.photo > 0 && h("button", { class: "ghost", onclick: async () => { await act(() => api("DELETE", `/children/${cid}/photo`), t("saved")); route(); } },
            t("remove_photo"))))),
    h("div", { class: "card" }, quickActions(c)),
    h("div", { class: "tabs", role: "tablist" }, TABS.map(k =>
      h("button", { class: k === tab ? "on" : "", role: "tab", "aria-selected": String(k === tab), onclick: () => go(`#/child/${cid}/${k}`) }, t("tab_" + k)))),
    body));
  const views = { overview: tabOverview, usage: tabUsage, time: tabTime, apps: tabApps, web: tabWeb, tasks: tabTasks, devices: tabDevices };
  await views[tab](c, body);
}

/* Shared policy editing: mutate a copy, save with PUT. */
async function savePolicy(c, policy) {
  const r = await act(() => api("PUT", `/children/${c.id}/policy`, policy), t("saved"));
  c.policy = r.policy;
  return r;
}

/* New apps on the child's phone stay closed until a parent answers. */
function pendingAppsCard(c) {
  const list = (c.policy && c.policy.approve_new_apps !== false && c.policy.pending_apps) || [];
  if (!list.length) return null;
  const label = pkg => (c.apps.find(a => a.package === pkg) || {}).label || pkg;
  const decide = async (pkg, allow) => {
    const r = await act(() => api("POST", `/children/${c.id}/apps/decision`, { package: pkg, allow }), t(allow ? "app_allowed_toast" : "app_blocked_toast"));
    if (r) { c.policy = r.policy; route(); }
  };
  return h("div", { class: "card warnbox", "data-pending-apps": "" },
    h("h2", null, "📲 " + t("apps_waiting")), h("p", { class: "muted" }, t("apps_waiting_help")),
    h("div", { class: "list" }, list.map(pkg => h("div", { class: "row between", "data-pending": pkg },
      h("b", null, label(pkg)),
      h("div", { class: "row" },
        h("button", { onclick: () => decide(pkg, false) }, t("app_block")),
        h("button", { class: "pri", onclick: () => decide(pkg, true) }, t("app_allow")))))));
}

async function tabOverview(c, body) {
  const p = c.policy;
  const waiting = pendingAppsCard(c);
  if (waiting) body.append(waiting);
  const u = await api("GET", `/children/${c.id}/usage?days=1`);
  const today = u.days[u.days.length - 1];
  body.append(
    h("div", { class: "grid" },
      h("div", { class: "card" }, h("h2", null, t("today")), h("div", { class: "big" }, fmtMin(c.today.used_minutes)),
        h("p", { class: "muted" }, c.today.limit_minutes === null ? t("no_daily_limit") : t("of_limit", { limit: fmtMin(c.today.limit_minutes + c.today.bonus_minutes) })),
        h("p", { class: "muted" }, t("blocked_attempts_n", { n: today ? today.blocked_attempts : 0 }))),
      h("div", { class: "card" }, h("h2", null, t("protection")),
        h("p", null, p.paused ? h("span", { class: "pill warn" }, t("paused")) : h("span", { class: "pill" }, t("active"))),
        h("div", { class: "row" },
          h("button", { onclick: async () => { await savePolicy(c, { ...p, paused: !p.paused }); route(); } }, p.paused ? t("resume") : t("pause_all")))),
      h("div", { class: "card" }, h("h2", null, t("top_apps_today")),
        today && today.apps.length ? h("table", null, today.apps.slice(0, 6).map(a => h("tr", null, h("td", null, a.label || a.package), h("td", null, fmtMin(a.minutes)))))
          : h("p", { class: "muted" }, t("no_data")))));
  body.append(h("div", { class: "card" }, h("h2", null, t("child_profile")),
    h("div", { class: "row" },
      h("button", { onclick: async () => {
        const r = await prompt2(t("edit"), [
          { name: "name", label: t("child_name"), value: c.name, maxLength: 60 },
          { name: "birth_year", label: t("birth_year"), type: "number", value: c.birth_year ?? "", min: 1990, max: 2100, required: false }]);
        if (r) { await act(() => api("PATCH", "/children/" + c.id, { name: r.name, birth_year: r.birth_year || null }), t("saved")); route(); }
      } }, t("edit")),
      h("button", { class: "bad", onclick: async () => {
        if (await confirmBox(t("delete_child_confirm", { name: c.name }), true)) {
          await act(() => api("DELETE", "/children/" + c.id), t("deleted"));
          go("#/");
        }
      } }, t("delete_child")))));
}

async function tabUsage(c, body) {
  let days = 7;
  const box = h("div");
  const sel = h("select", { onchange: e => { days = Number(e.target.value); draw(); } },
    [7, 14, 30].map(n => h("option", { value: n }, t("last_n_days", { n }))));
  body.append(h("div", { class: "row between", style: "margin-bottom:12px" }, h("h2", null, t("tab_usage")), sel), box);
  async function draw() {
    box.replaceChildren(loading());
    const u = await api("GET", `/children/${c.id}/usage?days=${days}`);
    const max = Math.max(60, ...u.days.map(d => d.total_minutes));
    box.replaceChildren(
      h("div", { class: "card" },
        h("p", { class: "muted" }, t("daily_average", { v: fmtMin(u.average_minutes) })),
        h("div", { class: "chart", role: "img", "aria-label": t("tab_usage") }, u.days.map(d =>
          h("div", { class: "c", title: d.day + ": " + fmtMin(d.total_minutes) },
            h("span", null, d.total_minutes ? fmtMin(d.total_minutes) : ""),
            h("i", { style: "height:" + Math.round(d.total_minutes / max * 100) + "%" }),
            h("span", null, days > 14 ? d.day.slice(8) : fmtDay(d.day)))))),
      h("div", { class: "card" }, h("h2", null, t("top_apps")),
        u.top_apps.length ? h("table", { class: "hide2" },
          h("tr", null, h("th", null, t("app")), h("th", null, t("category")), h("th", null, t("time_spent"))),
          u.top_apps.map(a => h("tr", null, h("td", null, a.label || a.package), h("td", null, t("cat_" + (a.category || "other"))), h("td", null, fmtMin(a.minutes)))))
          : h("p", { class: "muted" }, t("no_data"))));
  }
  await draw();
}

function minutesInput(value, allowEmpty) {
  return h("input", { type: "number", min: 0, max: 1440, value: value ?? "", placeholder: allowEmpty ? t("unlimited") : "", style: "width:120px" });
}

async function tabTime(c, body) {
  const p = structuredClone(c.policy);
  const daily = minutesInput(p.daily_limit_minutes, true);
  const weekend = minutesInput(p.weekend_limit_minutes, true);
  const sharedBox = h("input", { type: "checkbox", checked: p.shared_limit !== false, "data-shared-limit": "" });
  const wd = WEEKDAYS();
  const weekendBoxes = wd.map((n, i) => h("label", { class: "chk" }, h("input", { type: "checkbox", checked: p.weekend_days.includes(i + 1), value: i + 1 }), n));
  const num = el => el.value === "" ? null : Math.max(0, Math.min(1440, Number(el.value)));
  // A different limit for each weekday (Monday first); an empty box means no limit that day.
  const perDayBox = h("input", { type: "checkbox", checked: Array.isArray(p.day_limits), "data-day-limits": "" });
  const dayInputs = [1, 2, 3, 4, 5, 6, 7].map(d => minutesInput(Array.isArray(p.day_limits) ? p.day_limits[d - 1]
    : (p.weekend_limit_minutes != null && p.weekend_days.includes(d) ? p.weekend_limit_minutes : p.daily_limit_minutes), true));
  const dayOrder = LANG === "ar" ? [6, 7, 1, 2, 3, 4, 5] : [1, 2, 3, 4, 5, 6, 7];
  const perDayBox2 = h("div", { class: "day-limits" }, dayOrder.map(d => h("label", { class: "f", "data-day": d }, wd[d - 1], dayInputs[d - 1])));
  const simple = h("div", null,
    h("label", { class: "f" }, t("daily_limit_minutes"), daily),
    h("label", { class: "f" }, t("weekend_limit_minutes"), weekend),
    h("div", { class: "muted" }, t("weekend_days")), h("div", null, weekendBoxes));
  const showMode = () => { perDayBox2.hidden = !perDayBox.checked; simple.hidden = perDayBox.checked; };
  perDayBox.onchange = () => {
    if (perDayBox.checked && !Array.isArray(p.day_limits)) {  // start from the limits entered above
      const wdays = weekendBoxes.map(l => l.firstChild).filter(x => x.checked).map(x => Number(x.value));
      dayInputs.forEach((el, i) => { el.value = weekend.value !== "" && wdays.includes(i + 1) ? weekend.value : daily.value; });
    }
    showMode();
  };
  showMode();

  const schedList = h("div", { class: "list" });
  function drawSchedules() {
    schedList.replaceChildren(...p.schedules.map((s, idx) => {
      const days = wd.map((n, i) => h("label", { class: "chk" }, h("input", { type: "checkbox", checked: s.days.includes(i + 1),
        onchange: e => { const d = i + 1; s.days = e.target.checked ? [...new Set([...s.days, d])].sort() : s.days.filter(x => x !== d); } }), n));
      return h("div", { "data-schedule": s.id },
        h("div", { class: "row between" },
          h("label", { class: "chk" }, h("input", { type: "checkbox", checked: s.enabled, onchange: e => { s.enabled = e.target.checked; } }),
            h("strong", null, s.name || t("sched_" + s.kind))),
          h("span", { class: "pill" }, t("sched_" + s.kind))),
        h("div", { class: "row" },
          h("label", { class: "row muted" }, t("from"), h("input", { type: "time", value: s.start, required: true, onchange: e => { s.start = e.target.value; } })),
          h("label", { class: "row muted" }, t("to"), h("input", { type: "time", value: s.end, required: true, onchange: e => { s.end = e.target.value; } })),
          s.kind === "custom" && h("button", { class: "ghost", onclick: () => { p.schedules.splice(idx, 1); drawSchedules(); } }, t("remove"))),
        h("div", null, days),
        h("p", { class: "muted" }, t("sched_hint_" + s.kind)));
    }));
  }
  drawSchedules();
  const addKind = h("select", null, ["exam", "study", "custom"].map(k => h("option", { value: k }, t("sched_" + k))));

  body.append(
    h("div", { class: "card" }, h("h2", null, t("daily_limits")),
      h("label", { class: "chk" }, perDayBox, t("day_limits_title")),
      h("p", { class: "muted" }, t("day_limits_desc")),
      simple, perDayBox2,
      h("label", { class: "chk", style: "margin-top:12px" }, sharedBox, t("shared_limit_title")),
      h("p", { class: "muted" }, t("shared_limit_desc")),
      h("p", { class: "muted" }, t("limit_hint"))),
    h("div", { class: "card" }, h("h2", null, t("schedules")), schedList,
      h("div", { class: "row", style: "margin-top:12px" }, addKind,
        h("button", { onclick: () => {
          const kind = addKind.value;
          const presets = { exam: ["08:00", "14:00"], study: ["16:00", "18:00"], custom: ["12:00", "13:00"] };
          p.schedules.push({ id: kind + "-" + Date.now().toString(36), kind, name: "", days: [1, 2, 3, 4, 5], start: presets[kind][0], end: presets[kind][1], enabled: true, allowed_packages: [] });
          drawSchedules();
        } }, "+ " + t("add_schedule")))),
    h("div", { class: "row" }, h("button", { class: "pri", "data-test": "save-time", onclick: async () => {
      p.daily_limit_minutes = num(daily);
      p.weekend_limit_minutes = num(weekend);
      p.day_limits = perDayBox.checked ? dayInputs.map(num) : null;
      p.shared_limit = sharedBox.checked;
      p.weekend_days = weekendBoxes.map(l => l.firstChild).filter(x => x.checked).map(x => Number(x.value));
      if (p.schedules.some(s => !s.days.length || s.start === s.end)) { toast(t("err_schedule")); return; }
      await savePolicy(c, p);
    } }, t("save"))));
}

async function tabApps(c, body) {
  const p = structuredClone(c.policy);
  const rules = new Map(p.app_rules.map(r => [r.package, r]));
  const cats = ["game", "social", "video", "audio", "image", "news", "maps", "productivity", "other"];
  const catBoxes = cats.map(k => h("label", { class: "chk" }, h("input", { type: "checkbox", value: k, checked: p.blocked_categories.includes(k) }), t("cat_" + k)));
  const filter = h("input", { type: "search", placeholder: t("search"), oninput: () => draw() });
  const table = h("tbody");
  const apps = c.apps.filter(a => !a.system);
  // apps with a rule but no longer reported keep their rule visible
  for (const r of p.app_rules) if (!apps.find(a => a.package === r.package)) apps.push({ package: r.package, label: r.package, category: "other" });

  function draw() {
    const q = filter.value.trim().toLowerCase();
    table.replaceChildren(...apps.filter(a => !q || (a.label || "").toLowerCase().includes(q) || a.package.includes(q)).map(a => {
      const r = rules.get(a.package);
      const mode = h("select", { onchange: e => {
        const v = e.target.value;
        if (v === "default") rules.delete(a.package);
        else rules.set(a.package, { package: a.package, mode: v, limit_minutes: v === "limit" ? (rules.get(a.package)?.limit_minutes || 30) : null });
        draw();
      } }, ["default", "allow", "block", "limit"].map(m => h("option", { value: m, selected: (r ? r.mode : "default") === m }, t("mode_" + m))));
      const lim = r && r.mode === "limit" ? h("input", { type: "number", min: 1, max: 1440, value: r.limit_minutes, style: "width:80px",
        onchange: e => { r.limit_minutes = Math.max(1, Math.min(1440, Number(e.target.value) || 30)); } }) : null;
      return h("tr", { "data-pkg": a.package },
        h("td", null, a.label || a.package, h("div", { class: "muted ltr" }, a.package)),
        h("td", null, t("cat_" + (a.category || "other"))),
        h("td", null, h("div", { class: "row" }, mode, lim)));
    }));
  }
  draw();
  body.append(
    h("div", { class: "card" }, h("h2", null, t("blocked_categories")), h("div", null, catBoxes)),
    h("div", { class: "card" },
      h("div", { class: "row between" }, h("h2", null, t("app_rules")), filter),
      apps.length ? h("table", { class: "hide2" }, h("thead", null, h("tr", null, h("th", null, t("app")), h("th", null, t("category")), h("th", null, t("rule")))), table)
        : h("p", { class: "muted" }, t("no_apps_yet"))),
    h("div", { class: "row" }, h("button", { class: "pri", onclick: async () => {
      p.blocked_categories = catBoxes.map(l => l.firstChild).filter(x => x.checked).map(x => x.value);
      p.app_rules = [...rules.values()];
      await savePolicy(c, p);
    } }, t("save"))));
  body.append(contactsCard(c));
  const approve = h("input", { type: "checkbox", checked: c.policy.approve_new_apps !== false, "data-approve-apps": "" });
  body.append(h("div", { class: "card" }, h("h2", null, "📲 " + t("approve_new_apps")),
    h("p", { class: "muted" }, t("approve_new_apps_desc")),
    h("label", { class: "chk" }, approve, t("approve_new_apps")),
    h("button", { class: "pri", onclick: async () => { const p = structuredClone(c.policy); p.approve_new_apps = approve.checked; await savePolicy(c, p); } }, t("save"))));
  const waiting = pendingAppsCard(c);
  if (waiting) body.prepend(waiting);
  const risk = h("input", { type: "checkbox", checked: c.policy.risk_alerts !== false, "data-risk-alerts": "" });
  body.append(h("div", { class: "card" }, h("h2", null, "🛡️ " + t("risk_alerts")),
    h("p", { class: "muted" }, t("risk_alerts_desc")),
    h("label", { class: "chk" }, risk, t("risk_alerts_switch")),
    h("button", { class: "pri", onclick: async () => { const p = structuredClone(c.policy); p.risk_alerts = risk.checked; await savePolicy(c, p); } }, t("save"))));
}

/* Calls from strangers: block or report numbers not in the child's contacts nor in the trusted list. */
function contactsCard(c) {
  const cp = Object.assign({ block_unknown_calls: false, alert_unknown_calls: true, trusted: [] }, c.policy.contacts || {});
  let trusted = cp.trusted.slice();
  const block = h("input", { type: "checkbox", checked: cp.block_unknown_calls, "data-block-unknown": "" });
  const alert = h("input", { type: "checkbox", checked: cp.alert_unknown_calls });
  const list = h("div", { class: "list" });
  const draw = () => list.replaceChildren(...(trusted.length ? trusted.map((tc, i) => h("div", { class: "row between" },
    h("span", null, h("b", null, tc.name), " · ", h("span", { class: "ltr muted" }, tc.number)),
    h("button", { class: "ghost", onclick: () => { trusted.splice(i, 1); draw(); } }, t("delete"))))
    : [h("p", { class: "muted" }, t("trusted_none"))]));
  draw();
  return h("div", { class: "card", "data-contacts": "" },
    h("h2", null, "📞 " + t("calls_strangers")),
    h("p", { class: "muted" }, t("calls_strangers_desc")),
    h("label", { class: "chk" }, block, t("block_unknown_calls")),
    h("label", { class: "chk" }, alert, t("alert_unknown_calls")),
    h("h3", null, t("trusted_contacts")), list,
    h("div", { class: "row" },
      h("button", { "data-add-trusted": "", onclick: async () => {
        const r = await prompt2(t("add_trusted"), [{ name: "name", label: t("contact_name"), maxLength: 60 },
          { name: "number", label: t("contact_number"), type: "tel", maxLength: 24 }], t("add"));
        if (!r) return;
        if (!/^\+?[0-9 ()-]{3,24}$/.test(r.number.trim())) return toast(t("err_invalid_input"));
        trusted.push({ name: r.name.trim(), number: r.number.trim() }); draw();
      } }, "+ " + t("add_trusted")),
      h("button", { class: "pri", "data-contacts-save": "", onclick: async () => {
        const p = structuredClone(c.policy);
        p.contacts = { block_unknown_calls: block.checked, alert_unknown_calls: alert.checked, trusted };
        await savePolicy(c, p);
      } }, t("save"))));
}

function domainArea(list) {
  return h("textarea", { rows: 5, class: "ltr", style: "width:100%", placeholder: "example.com", value: list.join("\n") });
}

async function tabWeb(c, body) {
  const p = structuredClone(c.policy);
  const w = p.web;
  const enabled = h("input", { type: "checkbox", checked: w.enabled });
  const safe = h("input", { type: "checkbox", checked: w.safe_dns });
  const cats = ["adult", "gambling", "social", "games", "video"];
  const catBoxes = cats.map(k => h("label", { class: "chk" }, h("input", { type: "checkbox", value: k, checked: w.blocked_categories.includes(k) }), t("webcat_" + k)));
  const blocked = domainArea(w.blocked_domains), allowed = domainArea(w.allowed_domains);
  const lines = el => el.value.split(/[\s,]+/).map(s => s.trim()).filter(Boolean);
  body.append(
    h("div", { class: "card" }, h("h2", null, t("web_filter")),
      h("label", { class: "chk" }, enabled, t("web_enabled")),
      h("br"),
      h("label", { class: "chk" }, safe, t("safe_dns")),
      h("p", { class: "muted" }, t("web_hint")),
      h("h3", null, t("blocked_categories")), h("div", null, catBoxes)),
    h("div", { class: "grid" },
      h("div", { class: "card" }, h("h2", null, t("blocked_domains")), blocked),
      h("div", { class: "card" }, h("h2", null, t("allowed_domains")), allowed, h("p", { class: "muted" }, t("allowed_hint")))),
    h("div", { class: "row" }, h("button", { class: "pri", onclick: async () => {
      p.web = { enabled: enabled.checked, safe_dns: safe.checked,
        blocked_categories: catBoxes.map(l => l.firstChild).filter(x => x.checked).map(x => x.value),
        blocked_domains: lines(blocked), allowed_domains: lines(allowed) };
      try {
        await savePolicy(c, p);
        blocked.value = c.policy.web.blocked_domains.join("\n");
        allowed.value = c.policy.web.allowed_domains.join("\n");
      } catch (e) { /* toast shown */ }
    } }, t("save"))));
}

async function tabTasks(c, body) {
  const box = h("div");
  body.append(h("div", { class: "row between", style: "margin-bottom:12px" }, h("h2", null, t("tab_tasks")),
    h("button", { class: "pri", onclick: async () => {
      const r = await prompt2(t("new_task"), [
        { name: "title", label: t("task_title"), maxLength: 120 },
        { name: "reward_minutes", label: t("reward_minutes"), type: "number", value: 15, min: 0, max: 240 },
        { name: "reward_points", label: t("reward_points"), type: "number", value: 10, min: 0, max: 1000 }], t("add"));
      if (r) { await act(() => api("POST", `/children/${c.id}/tasks`, { title: r.title, reward_minutes: r.reward_minutes || 0, reward_points: r.reward_points || 0 }), t("saved")); draw(); }
    } }, "+ " + t("new_task"))), box);
  const rw = Object.assign({ enabled: true, cost_15: 20, daily_max_minutes: 60 }, c.policy.rewards || {});
  const rwOn = h("input", { type: "checkbox", checked: rw.enabled, "data-rewards-on": "" });
  const rwCost = h("input", { type: "number", min: 1, max: 1000, value: rw.cost_15, "data-rewards-cost": "" });
  const rwMax = h("input", { type: "number", min: 0, max: 240, step: 15, value: rw.daily_max_minutes });
  body.append(h("div", { class: "card" }, h("h2", null, "★ " + t("rewards")),
    h("p", { class: "muted" }, t("rewards_hint")),
    h("label", { class: "chk" }, rwOn, t("rewards_enabled")),
    h("div", { class: "row" },
      h("label", { class: "f" }, t("rewards_cost"), rwCost),
      h("label", { class: "f" }, t("rewards_max"), rwMax)),
    h("button", { class: "pri", "data-rewards-save": "", onclick: async () => {
      const p = structuredClone(c.policy);
      p.rewards = { enabled: rwOn.checked, cost_15: Math.max(1, +rwCost.value || 20), daily_max_minutes: Math.max(0, +rwMax.value || 0) };
      await savePolicy(c, p);
    } }, t("save"))));
  async function draw() {
    const r = await api("GET", `/children/${c.id}/tasks`);
    box.replaceChildren(h("div", { class: "card" },
      h("div", { class: "row between" }, h("p", { class: "muted" }, t("points_n", { n: r.points })),
        h("button", { "data-give-points": "", onclick: async () => {
          const g = await prompt2(t("give_points"), [
            { name: "delta", label: t("points"), type: "number", value: 10, min: -1000, max: 1000 },
            { name: "reason", label: t("points_reason"), maxLength: 100, required: false }], t("give"));
          if (g && +g.delta) { await act(() => api("POST", `/children/${c.id}/points`, { delta: +g.delta, reason: g.reason || "" }), t("saved")); draw(); }
        } }, "★ " + t("give_points"))),
      r.tasks.length ? h("div", { class: "list" }, r.tasks.map(tk => h("div", null,
        h("div", { class: "row between" }, h("strong", null, tk.title), h("span", { class: "pill" + (tk.status === "submitted" ? " warn" : "") }, t("task_" + tk.status))),
        h("div", { class: "muted" }, t("reward", { m: fmtMin(tk.reward_minutes), p: tk.reward_points }), tk.note ? " · " + tk.note : ""),
        h("div", { class: "row", style: "margin-top:6px" },
          (tk.status === "submitted" || tk.status === "open") && h("button", { class: "pri", onclick: async () => { await act(() => api("POST", `/tasks/${tk.id}/decide`, { approve: true }), t("approved")); draw(); } }, t("approve")),
          tk.status === "submitted" && h("button", { onclick: async () => { await act(() => api("POST", `/tasks/${tk.id}/decide`, { approve: false }), t("sent_back")); draw(); } }, t("send_back")),
          h("button", { class: "ghost", onclick: async () => { if (await confirmBox(t("delete_task_confirm"), true)) { await act(() => api("DELETE", `/tasks/${tk.id}`)); draw(); } } }, t("delete"))))))
        : h("p", { class: "muted" }, t("no_tasks"))));
  }
  await draw();
}

async function tabDevices(c, body) {
  const codeBox = h("div");
  body.append(
    h("div", { class: "card" }, h("h2", null, t("pair_device")),
      h("ol", { class: "muted" }, h("li", null, t("pair_step1")), h("li", null, t("pair_step2")), h("li", null, t("pair_step3"))),
      codeBox,
      h("button", { class: "pri", "data-test": "pair-code", onclick: async () => {
        const r = await act(() => api("POST", `/children/${c.id}/pairing-code`));
        const left = h("p", { class: "muted" });
        codeBox.replaceChildren(h("div", { class: "code", dir: "ltr", "data-code": r.code }, r.code.slice(0, 4) + " " + r.code.slice(4)), left);
        const tick = () => {
          const s = r.expires - Math.floor(Date.now() / 1000);
          if (!left.isConnected) return;
          if (s <= 0) { codeBox.replaceChildren(h("p", { class: "muted" }, t("code_expired"))); return; }
          left.textContent = t("code_expires_in", { m: Math.floor(s / 60), s: String(s % 60).padStart(2, "0") });
          setTimeout(tick, 1000);
        };
        tick();
      } }, t("generate_code"))),
    h("div", { class: "card" }, h("h2", null, t("devices")),
      c.devices.length ? h("div", { class: "list" }, c.devices.map(d => {
        const hl = d.health || {};
        const pc = /^Windows/.test(d.os_version || "");
        const checks = pc ? [["pc_guard", hl.accessibility], ["pc_agent", hl.usage_access]]
          : [["accessibility", hl.accessibility], ["usage_access", hl.usage_access], ["vpn", hl.vpn], ["device_admin", hl.device_admin],
             ["battery_free", hl.battery_optimization_ignored]];
        if (hl.location !== undefined && hl.location !== null) checks.push(["location", hl.location]);
        if (hl.device_owner) checks.push(["owner", true]);
        if (hl.self_repair) checks.push(["repair", true]);
        return h("div", null,
          h("div", { class: "row between" }, h("strong", null, d.name), h("span", { class: "muted" }, t("last_seen", { v: ago(d.last_seen) }))),
          h("div", { class: "muted" }, [d.model, d.os_version && (/^(Android|Windows)/.test(d.os_version) ? d.os_version : "Android " + d.os_version), d.app_version && "v" + d.app_version, hl.battery != null && t("battery_n", { n: hl.battery })].filter(Boolean).join(" · ")),
          h("div", { class: "row", style: "margin:6px 0" }, checks.map(([k, ok]) => h("span", { class: "pill" + (ok ? "" : " bad") }, (ok ? "✓ " : "✗ ") + t("prot_" + k)))),
          h("button", { class: "bad", onclick: async () => {
            if (await confirmBox(t("unlink_confirm", { name: d.name }), true)) { await act(() => api("DELETE", "/devices/" + d.id), t("deleted")); route(); }
          } }, t("unlink")));
      })) : h("p", { class: "muted" }, t("no_devices"))));
}

/* ------------------------------------------------------------ requests -- */
async function viewRequests() {
  render(shell("requests", loading()));
  const [pending, all] = await Promise.all([api("GET", "/requests"), api("GET", "/requests?status=all")]);
  const history = all.requests.filter(r => r.status !== "pending").slice(0, 30);
  const describe = r => r.kind === "unlock_code" ? t("req_unlock_code") : r.kind === "unblock_app" ? t("req_unblock", { app: r.package || "?", m: fmtMin(r.minutes) }) : t("req_extra", { m: fmtMin(r.minutes) });
  render(shell("requests",
    h("h1", null, t("nav_requests")),
    h("div", { class: "card" }, h("h2", null, t("pending")),
      pending.requests.length ? h("div", { class: "list" }, pending.requests.map(r => {
        if (r.kind === "unlock_code") return h("div", { "data-request": r.id },
          h("div", { class: "row between" }, h("strong", null, r.child_name), h("span", { class: "muted" }, ago(r.created))),
          h("div", null, describe(r)),
          h("div", { class: "row", style: "margin-top:6px" },
            h("button", { class: "pri", onclick: async () => {
              const res = await act(() => api("POST", `/requests/${r.id}/decide`, { approve: true }));
              modal(t("unlock_code_title"), h("div", null,
                h("div", { class: "code", dir: "ltr", "data-unlock-code": res.unlock_code }, res.unlock_code.slice(0, 3) + " " + res.unlock_code.slice(3)),
                h("p", { class: "muted" }, t("unlock_code_msg", { child: r.child_name }))),
                close => [h("button", { class: "pri", onclick: () => { close(); route(); } }, t("ok"))]);
            } }, t("give_unlock_code")),
            h("button", { onclick: async () => { await act(() => api("POST", `/requests/${r.id}/decide`, { approve: false }), t("denied")); route(); } }, t("deny"))));
        const mins = h("input", { type: "number", min: 1, max: 600, value: r.minutes, style: "width:90px" });
        return h("div", { "data-request": r.id },
          h("div", { class: "row between" }, h("strong", null, r.child_name), h("span", { class: "muted" }, ago(r.created))),
          h("div", null, describe(r)), r.reason && h("div", { class: "muted" }, "“" + r.reason + "”"),
          h("div", { class: "row", style: "margin-top:6px" }, mins,
            h("button", { class: "pri", onclick: async () => { await act(() => api("POST", `/requests/${r.id}/decide`, { approve: true, minutes: Number(mins.value) || r.minutes }), t("approved")); route(); } }, t("approve")),
            h("button", { onclick: async () => { await act(() => api("POST", `/requests/${r.id}/decide`, { approve: false }), t("denied")); route(); } }, t("deny"))));
      })) : h("p", { class: "muted" }, t("no_pending"))),
    h("div", { class: "card" }, h("h2", null, t("history")),
      history.length ? h("table", null, history.map(r => h("tr", null,
        h("td", null, r.child_name), h("td", null, describe(r)),
        h("td", null, h("span", { class: "pill" + (r.status === "denied" ? " bad" : "") }, t("status_" + r.status))),
        h("td", { class: "muted" }, fmtTime(r.decided || r.created)))))
        : h("p", { class: "muted" }, t("no_data")))));
}

/* -------------------------------------------------------- weekly report -- */
async function viewReport(monthly) {
  render(shell("report", loading()));
  const r = await api("GET", monthly ? "/reports/monthly" : "/reports/weekly");
  const ALERT_ICONS = { sos: "🆘", tamper_attempt: "⚠️", protection_off: "⚠️", device_offline: "📵", battery_low: "🔋", power_off: "📴", limit_reached: "⏰", blocked_app: "⛔" };
  const card = c => {
    const max = Math.max(60, ...c.days.map(d => d.total_minutes));
    const ch = c.change_percent;
    const trend = ch == null ? null : h("span", { class: "pill" + (ch > 10 ? " warn" : "") }, (ch > 0 ? "▲ " : ch < 0 ? "▼ " : "") + Math.abs(ch) + "% " + t(monthly ? "vs_last_month" : "vs_last_week"));
    const alerts = Object.entries(c.alerts || {});
    return h("div", { class: "card", "data-report": c.id },
      h("div", { class: "row between" }, h("div", { class: "row" }, photoEl(c, 44), h("h2", null, c.name)), trend),
      h("div", { class: "stats" },
        h("div", null, h("b", null, fmtMin(c.total_minutes)), h("span", { class: "muted" }, t("report_total"))),
        h("div", null, h("b", null, fmtMin(c.average_minutes)), h("span", { class: "muted" }, t("report_daily_avg"))),
        h("div", null, h("b", null, String(c.tasks_done)), h("span", { class: "muted" }, t("report_tasks"))),
        h("div", null, h("b", null, "★ " + c.points_earned), h("span", { class: "muted" }, t("report_points"))),
        h("div", null, h("b", null, String(c.blocked_attempts)), h("span", { class: "muted" }, t("report_blocked"))),
        h("div", null, h("b", null, fmtMin(c.extra_minutes)), h("span", { class: "muted" }, t("report_extra")))),
      h("div", { class: "chart" + (monthly ? " month" : ""), role: "img", "aria-label": t("nav_report") }, c.days.map((d, i) =>
        h("div", { class: "c", title: d.day + ": " + fmtMin(d.total_minutes) },
          h("span", null, d.total_minutes && !monthly ? fmtMin(d.total_minutes) : ""),
          h("i", { style: "height:" + Math.round(d.total_minutes / max * 100) + "%" }),
          h("span", null, !monthly ? fmtDay(d.day) : i % 5 === 0 ? String(Number(d.day.slice(8))) : "")))),
      h("p", { class: "muted" }, t(monthly ? "report_prev_month" : "report_prev_week", { m: fmtMin(c.previous_total_minutes || 0) })),
      c.top_apps.length ? h("div", null, h("h3", null, t("top_apps")),
        h("table", null, c.top_apps.map(a => h("tr", null, h("td", null, a.label || a.package), h("td", null, t("cat_" + (a.category || "other"))), h("td", null, fmtMin(a.minutes))))))
        : h("p", { class: "muted" }, t("no_data")),
      alerts.length ? h("p", null, h("b", null, t("alerts") + ": "), alerts.map(([k, n]) => h("span", { class: "pill warn", title: k }, (ALERT_ICONS[k] || "🔔") + " " + n)))
        : h("p", { class: "muted" }, "✓ " + t("report_no_alerts")));
  };
  const first = r.children[0];
  render(shell("report",
    h("div", { class: "row between" }, h("h1", null, "📊 " + t(monthly ? "monthly_report" : "nav_report")),
      h("div", { class: "row" },
        h("button", { class: "ghost" + (monthly ? "" : " on"), "data-report-span": "week", onclick: () => go("#/report") }, t("report_week")),
        h("button", { class: "ghost" + (monthly ? " on" : ""), "data-report-span": "month", onclick: () => go("#/report/month") }, t("report_month")))),
    first ? h("p", { class: "muted" }, fmtDay(first.from) + " – " + fmtDay(first.to)) : null,
    r.children.length ? h("div", { class: "grid" }, r.children.map(card)) : h("div", { class: "card" }, h("p", { class: "muted" }, t("no_children")))));
}

/* -------------------------------------------------------- notifications -- */
function describeEvent(e) {
  const d = e.data || {};
  const call = e.kind === "unknown_call" ? (d.detail || "").split("|") : null;
  const waiting = e.kind === "app_installed" && d.pending;
  const key = "ev_" + e.kind + (d.kind === "unlock_code" ? "_unlock" : "") + (e.kind === "risk_alert" ? "_" + d.detail : "") + (call && call[1] === "blocked" ? "_blocked" : "") + (waiting ? "_waiting" : d.risky ? "_risky" : "");
  const vars = { child: e.child_name || "", m: d.minutes != null ? fmtMin(d.minutes) : "", app: (["app_installed", "risk_alert", "app_allowed", "app_blocked"].includes(e.kind) ? d.label : null) || d.package || d.label || "", title: d.title || "", name: d.name || "", from: d.from || "", detail: call ? (call[0] === "hidden" ? t("hidden_number") : call[0]) : (d.detail || ""), b: d.battery != null ? d.battery : "?", p: d.points != null ? d.points : "" };
  return I18N.en[key] ? t(key, vars) : e.kind;
}

async function viewNotifications() {
  render(shell("notifications", loading()));
  let alertsOnly = location.hash.endsWith("/alerts");
  const r = await api("GET", "/notifications?limit=100" + (alertsOnly ? "&alerts_only=true" : ""));
  render(shell("notifications",
    h("div", { class: "row between" }, h("h1", null, t("nav_notifications")),
      h("div", { class: "row" },
        h("button", { class: "ghost" + (alertsOnly ? "" : " on"), onclick: () => go("#/notifications") }, t("all")),
        h("button", { class: "ghost" + (alertsOnly ? " on" : ""), onclick: () => go("#/notifications/alerts") }, t("alerts")),
        h("button", { onclick: async () => { await act(() => api("POST", "/notifications/read"), t("done")); route(); } }, t("mark_read")),
        r.events.length ? h("button", { class: "bad", "data-clear-all": "1", onclick: async () => {
          if (await confirmBox(t("notif_clear_confirm"), true)) { await act(() => api("DELETE", "/notifications"), t("done")); route(); }
        } }, t("notif_clear_all")) : null)),
    h("div", { class: "card" }, r.events.length ? h("div", { class: "list" }, r.events.map(e => h("div", null,
      h("div", { class: "row between" },
        h("span", null, e.alert && !e.read ? h("span", { class: "pill bad" }, t("new")) : null, " ", describeEvent(e)),
        h("span", { class: "row" }, h("span", { class: "muted" }, fmtTime(e.created)),
          h("button", { class: "ghost icon", title: t("delete"), "aria-label": t("delete"), "data-clear": e.id, onclick: async (ev) => {
            await act(() => api("DELETE", "/notifications/" + e.id));
            ev.target.closest(".list > div").remove();
          } }, "✕"))))))
      : h("p", { class: "muted" }, t("no_notifications")))));
}

/* ------------------------------------------------------------- settings -- */
async function viewSettings() {
  render(shell("settings", loading()));
  const [me, fam] = await Promise.all([api("GET", "/me"), api("GET", "/family")]);
  ME = me.account;
  const owner = ME.role === "owner";
  const name = h("input", { value: ME.name, maxLength: 80 });
  const pin = h("input", { type: "password", inputMode: "numeric", pattern: "\\d{4,8}", maxLength: 8, placeholder: "••••", autocomplete: "new-password" });
  const inviteBox = h("div");
  const joinCode = h("input", { inputMode: "numeric", pattern: "\\d{8}", maxLength: 8, placeholder: "12345678", class: "ltr" });
  render(shell("settings",
    h("h1", null, t("nav_settings")),
    h("div", { class: "grid" },
      h("div", { class: "card" }, h("h2", null, t("profile")),
        h("p", { class: "muted ltr" }, ME.email),
        h("label", { class: "f" }, t("your_name"), name),
        h("button", { class: "pri", onclick: () => act(() => api("PATCH", "/me", { name: name.value.trim() }), t("saved")) }, t("save"))),
      h("div", { class: "card" }, h("h2", null, t("parent_pin")),
        h("p", { class: "muted" }, fam.has_pin ? t("pin_set") : t("pin_missing")),
        h("p", { class: "muted" }, t("pin_hint")),
        h("div", { class: "row" }, pin, h("button", { class: "pri", onclick: async () => {
          if (!/^\d{4,8}$/.test(pin.value)) { toast(t("err_pin")); return; }
          await act(() => api("PUT", "/family/pin", { pin: pin.value }), t("saved"));
          pin.value = "";
        } }, t("save")))),
      h("div", { class: "card" }, h("h2", null, t("guardians")),
        h("div", { class: "list" }, fam.guardians.map(g => h("div", { class: "row between" },
          h("span", null, g.name, " ", h("span", { class: "muted" }, "(" + t("role_" + g.role) + ")")),
          owner && g.id !== ME.id && h("button", { class: "ghost", onclick: async () => {
            if (await confirmBox(t("remove_guardian_confirm", { name: g.name }), true)) { await act(() => api("DELETE", "/family/guardians/" + g.id), t("deleted")); route(); }
          } }, t("remove"))))),
        owner && h("div", null, inviteBox, h("button", { onclick: async () => {
          const r = await act(() => api("POST", "/family/invites"));
          inviteBox.replaceChildren(h("div", { class: "code", dir: "ltr" }, r.code), h("p", { class: "muted" }, t("invite_hint")));
        } }, t("invite_guardian")))),
      h("div", { class: "card" }, h("h2", null, t("join_family")),
        h("p", { class: "muted" }, t("join_hint")),
        h("div", { class: "row" }, joinCode, h("button", { onclick: async () => {
          if (!/^\d{8}$/.test(joinCode.value)) { toast(t("err_invalid_code")); return; }
          await act(() => api("POST", "/family/join", { code: joinCode.value }), t("saved"));
          go("#/");
        } }, t("join")))),
      h("div", { class: "card" }, h("h2", null, t("subscription")),
        h("p", null, t("plan_" + fam.plan.plan)),
        h("button", { class: "pri", onclick: () => go("#/billing") }, t("manage_subscription"))),
      h("div", { class: "card" }, h("h2", null, t("privacy")),
        h("p", { class: "muted" }, t("export_hint")),
        h("div", { class: "row" },
          h("button", { onclick: async () => {
            const data = await act(() => api("GET", "/me/export"));
            const url = URL.createObjectURL(new Blob([JSON.stringify(data, null, 2)], { type: "application/json" }));
            const a = h("a", { href: url, download: "aman-family-export.json" });
            document.body.append(a); a.click(); a.remove();
            setTimeout(() => URL.revokeObjectURL(url), 5000);
          } }, t("export_data")),
          h("button", { class: "bad", onclick: async () => {
            if (await confirmBox(owner ? t("delete_account_owner") : t("delete_account_guardian"), true)) {
              await act(() => api("DELETE", "/me"));
              store.token = null;
              go("#/login");
            }
          } }, t("delete_account")))),
      h("div", { class: "card" }, h("h2", null, t("session")),
        h("button", { onclick: async () => { try { await api("POST", "/auth/logout"); } catch (e) { /* ignore */ } store.token = null; go("#/login"); } }, t("logout"))))));
}

/* -------------------------------------------------------------- support -- */
async function viewSupport(tid) {
  render(shell("support", loading()));
  if (tid) return viewTicket(tid);
  const r = await api("GET", "/tickets");
  const subject = h("input", { required: true, minLength: 3, maxLength: 120 });
  const cat = h("select", null, ["technical", "billing", "account", "suggestion", "other"].map(k => h("option", { value: k }, t("tcat_" + k))));
  const body = h("textarea", { required: true, rows: 5, maxLength: 4000, style: "width:100%" });
  const form = h("form", { class: "card" }, h("h2", null, t("new_ticket")),
    h("label", { class: "f" }, t("subject"), subject),
    h("label", { class: "f" }, t("category"), cat),
    h("label", { class: "f" }, t("message"), body),
    h("button", { class: "pri", type: "submit", "data-test": "send-ticket" }, t("send")));
  form.addEventListener("submit", async e => {
    e.preventDefault();
    const tk = await act(() => api("POST", "/tickets", { subject: subject.value.trim(), category: cat.value, body: body.value.trim() }), t("ticket_sent"));
    go("#/support/" + tk.id);
  });
  render(shell("support",
    h("h1", null, t("nav_support")),
    h("div", { class: "grid" },
      h("div", { class: "card" }, h("h2", null, t("my_tickets")),
        r.tickets.length ? h("div", { class: "list" }, r.tickets.map(tk => h("div", { class: "row between", "data-ticket": tk.id },
          h("a", { href: "#/support/" + tk.id }, tk.subject),
          h("span", { class: "pill" + (tk.status === "answered" ? " warn" : "") }, t("tstatus_" + tk.status)))))
          : h("p", { class: "muted" }, t("no_tickets"))),
      form)));
}

async function viewTicket(tid) {
  const tk = await api("GET", "/tickets/" + tid);
  const reply = h("textarea", { rows: 3, maxLength: 4000, style: "width:100%" });
  render(shell("support",
    h("div", { class: "row between" }, h("h1", null, tk.subject), h("span", { class: "pill" }, t("tstatus_" + tk.status))),
    h("div", { class: "card" }, h("div", { class: "list" }, tk.messages.map(m => h("div", { "data-author": m.author },
      h("div", { class: "row between" }, h("strong", null, m.author === "staff" ? t("support_team") : m.author_name), h("span", { class: "muted" }, fmtTime(m.created))),
      h("div", { style: "white-space:pre-wrap" }, m.body))))),
    tk.status !== "closed" && h("div", { class: "card" }, reply,
      h("div", { class: "row", style: "margin-top:8px" },
        h("button", { class: "pri", onclick: async () => {
          if (!reply.value.trim()) return;
          await act(() => api("POST", `/tickets/${tid}/messages`, { body: reply.value.trim() }), t("ticket_sent"));
          route();
        } }, t("send")),
        h("button", { onclick: async () => { await act(() => api("POST", `/tickets/${tid}/close`), t("done")); route(); } }, t("close_ticket")))),
    h("button", { class: "ghost", onclick: () => go("#/support") }, "← " + t("back"))));
}

/* -------------------------------------------------------------- billing -- */
function money(cents, cur) {
  return new Intl.NumberFormat(locale(), { style: "currency", currency: cur }).format(cents / 100);
}

async function viewBilling() {
  render(shell("settings", loading()));
  const [b, me] = await Promise.all([api("GET", "/billing"), api("GET", "/me")]);
  const owner = me.account.role === "owner";
  const cur = b.current;
  render(shell("settings",
    h("h1", null, t("subscription")),
    b.provider === "test" && h("div", { class: "card", style: "border-color:var(--warn)" }, t("test_mode_note")),
    h("div", { class: "card" }, h("h2", null, t("current_plan")),
      h("div", { class: "big", "data-plan": cur.plan }, t("plan_" + cur.plan)),
      cur.premium && h("p", { class: "muted" }, (cur.cancel_at_period_end ? t("ends_on") : t("renews_on")) + " " + fmtTime(cur.period_end)),
      !cur.premium && b.free_child_limit != null && h("p", { class: "muted" }, t("free_limit", { n: b.free_child_limit })),
      owner && cur.premium && !cur.cancel_at_period_end && h("button", { class: "bad", onclick: async () => {
        if (await confirmBox(t("cancel_plan_confirm"), true)) { await act(() => api("POST", "/billing/cancel"), t("done")); route(); }
      } }, t("cancel_plan"))),
    h("div", { class: "grid" }, b.plans.map(p => h("div", { class: "card" },
      h("h2", null, t("plan_" + p.id)),
      h("div", { class: "big" }, money(p.amount_cents, p.currency)),
      h("p", { class: "muted" }, t("plan_desc_" + p.id)),
      h("ul", { class: "muted" }, ["feat_children", "feat_web", "feat_reports", "feat_support"].map(k => h("li", null, t(k)))),
      owner ? h("button", { class: "pri", "data-buy": p.id, onclick: () => payDialog(p) }, cur.premium ? t("extend") : t("subscribe"))
        : h("p", { class: "muted" }, t("owner_only"))))),
    h("div", { class: "card" }, h("h2", null, t("payments")),
      b.payments.length ? h("table", null, b.payments.map(p => h("tr", null,
        h("td", null, fmtTime(p.paid || p.created)), h("td", null, t("plan_" + p.plan)), h("td", null, money(p.amount_cents, p.currency)),
        h("td", null, h("span", { class: "pill" + (p.status === "failed" ? " bad" : "") }, t("pay_" + p.status))))))
        : h("p", { class: "muted" }, t("no_payments")))));
}

async function payDialog(plan) {
  const co = await act(() => api("POST", "/billing/checkout", { plan: plan.id }));
  const card = h("input", { name: "card", inputMode: "numeric", class: "ltr", placeholder: "4242 4242 4242 4242", required: true, autocomplete: "off" });
  const err = h("div", { class: "err" });
  modal(t("checkout") + " · " + money(co.amount_cents, co.currency),
    h("div", null, h("p", { class: "muted" }, t("test_card_hint")), h("label", { class: "f" }, t("card_number"), card), err),
    close => [
      h("button", { onclick: close }, t("cancel")),
      h("button", { class: "pri", "data-test": "pay", onclick: async () => {
        err.textContent = "";
        try {
          await api("POST", "/billing/test/pay", { checkout_id: co.checkout_id, card_number: card.value.replace(/\D/g, "") });
          close(); toast(t("payment_ok")); route();
        } catch (e) { close(); toast(errText(e)); route(); }
      } }, t("pay_now")),
    ]);
  card.focus();
}

/* ---------------------------------------------------------------- admin -- */
const adminStore = {
  get token() { return sessionStorage.getItem("aman.admin"); },
  set token(v) { v ? sessionStorage.setItem("aman.admin", v) : sessionStorage.removeItem("aman.admin"); },
};

async function adminApi(method, path, body) {
  const res = await fetch(API + "/admin" + path, { method, headers: { Authorization: "Bearer " + adminStore.token, "Content-Type": "application/json" },
    body: body === undefined ? undefined : JSON.stringify(body) });
  const data = await res.json().catch(() => null);
  if (!res.ok) throw new ApiError(res.status, (data && data.detail) || "error");
  return data;
}

async function viewAdmin(sub, id) {
  const top = (...c) => h("div", null,
    h("header", null, h("div", { class: "brand" }, h("img", { src: "icon.svg", alt: "" }), t("admin_panel")),
      h("nav", null, [["stats", "#/admin"], ["tickets", "#/admin/tickets"], ["families", "#/admin/families"]].map(([k, href]) =>
        h("button", { class: "ghost" + ((sub || "stats") === k ? " on" : ""), onclick: () => go(href) }, t("admin_" + k)))),
      h("div", { class: "sp" }), langPicker(),
      adminStore.token && h("button", { onclick: () => { adminStore.token = null; route(); } }, t("logout"))),
    h("main", null, c));
  if (!adminStore.token) {
    const tok = h("input", { type: "password", required: true, autocomplete: "off" });
    const err = h("div", { class: "err" });
    const f = h("form", { class: "card auth" }, h("h1", null, t("admin_panel")), h("label", { class: "f" }, t("admin_token"), tok), err,
      h("button", { class: "pri", type: "submit" }, t("login")));
    f.addEventListener("submit", async e => {
      e.preventDefault(); adminStore.token = tok.value.trim();
      try { await adminApi("GET", "/stats"); route(); } catch (ex) { adminStore.token = null; err.textContent = errText(ex); }
    });
    return render(top(f));
  }
  try {
    if (sub === "tickets" && id) {
      const tk = await adminApi("GET", "/tickets/" + id);
      const reply = h("textarea", { rows: 4, style: "width:100%", maxLength: 4000 });
      const closeIt = h("input", { type: "checkbox" });
      return render(top(
        h("h1", null, tk.subject), h("p", { class: "muted" }, tk.family_name + " · " + t("tcat_" + tk.category) + " · " + t("tstatus_" + tk.status)),
        h("div", { class: "card" }, h("div", { class: "list" }, tk.messages.map(m => h("div", null,
          h("div", { class: "row between" }, h("strong", null, m.author === "staff" ? t("support_team") : m.author_name), h("span", { class: "muted" }, fmtTime(m.created))),
          h("div", { style: "white-space:pre-wrap" }, m.body))))),
        h("div", { class: "card" }, reply, h("label", { class: "chk" }, closeIt, t("close_after_reply")),
          h("div", null, h("button", { class: "pri", "data-test": "admin-reply", onclick: async () => {
            if (!reply.value.trim()) return;
            await act(() => adminApi("POST", `/tickets/${id}/reply`, { body: reply.value.trim(), close: closeIt.checked }), t("ticket_sent"));
            go("#/admin/tickets");
          } }, t("send"))))));
    }
    if (sub === "tickets") {
      const r = await adminApi("GET", "/tickets?status=all");
      return render(top(h("h1", null, t("admin_tickets")), h("div", { class: "card" },
        r.tickets.length ? h("table", null, r.tickets.map(tk => h("tr", { "data-ticket": tk.id },
          h("td", null, h("a", { href: "#/admin/tickets/" + tk.id }, tk.subject)), h("td", null, tk.family_name),
          h("td", null, t("tcat_" + tk.category)),
          h("td", null, h("span", { class: "pill" + (tk.status === "open" ? " warn" : "") }, t("tstatus_" + tk.status))),
          h("td", { class: "muted" }, fmtTime(tk.updated))))) : h("p", { class: "muted" }, t("no_tickets")))));
    }
    if (sub === "families") {
      const q = h("input", { type: "search", placeholder: t("search") });
      const box = h("div");
      const load = async () => {
        const r = await adminApi("GET", "/families?q=" + encodeURIComponent(q.value.trim()));
        box.replaceChildren(h("table", null, h("tr", null, h("th", null, t("family_name")), h("th", null, t("email")), h("th", null, t("children")), h("th", null, t("current_plan")), h("th", null, t("created"))),
          r.families.map(f => h("tr", null, h("td", null, f.name), h("td", { class: "ltr" }, f.owner_email), h("td", null, f.children),
            h("td", null, t("plan_" + f.plan.plan)), h("td", { class: "muted" }, fmtTime(f.created))))));
      };
      q.addEventListener("change", load);
      render(top(h("div", { class: "row between" }, h("h1", null, t("admin_families")), q), h("div", { class: "card" }, box)));
      return load();
    }
    const s = await adminApi("GET", "/stats");
    const tile = (k, v) => h("div", { class: "card", "data-stat": k }, h("div", { class: "muted" }, t("stat_" + k)), h("div", { class: "big" }, v));
    return render(top(h("h1", null, t("admin_stats")),
      h("div", { class: "grid" }, ["families", "accounts", "children", "devices", "devices_active_24h", "premium_families", "open_tickets"].map(k => tile(k, s[k])),
        tile("revenue", Object.entries(s.revenue).map(([c, v]) => money(v, c)).join(" · ") || "0")),
      h("p", { class: "muted" }, t("billing_provider_is", { p: s.billing_provider }))));
  } catch (e) {
    if (e.status === 401 || e.status === 404) { adminStore.token = null; toast(errText(e)); return route(); }
    throw e;
  }
}

/* --------------------------------------------------------------- router -- */
async function route() {
  applyLang();
  const parts = (location.hash.replace(/^#\/?/, "") || "").split("/");
  const [page, a, b] = parts;
  if (page === "admin") return viewAdmin(a, b);
  if (store.token) Call.connect(); else Call.close();
  if (page !== "chat") { Chat.conv = null; Chat.cleanup(); }
  if (!store.token && page !== "register") { if (page !== "login") history.replaceState(null, "", "#/login"); return viewAuth("login"); }
  if (!store.token) return viewAuth("register");
  try {
    setTimeout(() => { Chat.badge(); if (ChatCrypto.supported()) ChatCrypto.ensure().catch(() => {}); }, 0);
    switch (page) {
      case "login": case "register": return go("#/");
      case "child": return await viewChild(a, b);
      case "map": return a ? await Loc.viewChild(a) : await Loc.view();
      case "chat": return a ? await Chat.view(decodeURIComponent(a)) : await Chat.viewList();
      case "requests": return await viewRequests();
      case "report": return await viewReport(a === "month");
      case "notifications": return await viewNotifications();
      case "settings": return await viewSettings();
      case "support": return await viewSupport(a);
      case "billing": return await viewBilling();
      default: return await viewHome();
    }
  } catch (e) {
    if (e.status === 401) return;
    render(shell("", h("div", { class: "card" }, h("h2", null, errText(e)), h("button", { onclick: route }, t("retry")))));
  }
}

window.addEventListener("hashchange", route);
route();
// Refresh the home view periodically so usage stays current.
setInterval(() => { if (store.token && /^#?\/?$/.test(location.hash) && !document.querySelector("dialog")) route(); }, 60000);
