/* AMAN FAMILY - end-to-end encrypted family chat in the web dashboard.
   Scheme v1, the same as the phones (see server/tools/chat_crypto.py): every signed-in app has a P-256
   key pair, a message is AES-256-GCM encrypted with a random key that is wrapped for each recipient app
   through ECDH + HKDF, and attachments are encrypted before upload. The private key of this browser is a
   non-extractable WebCrypto key kept in IndexedDB: it never leaves the browser, the server never sees it. */
"use strict";

const ChatCrypto = {
  V: "aman-chat-v1",
  enc: new TextEncoder(),
  dec: new TextDecoder(),
  id: null,          // {priv, pub (base64 SPKI)}
  keyId: null,

  b64(buf) {
    const b = new Uint8Array(buf); let s = "";
    for (let i = 0; i < b.length; i += 0x8000) s += String.fromCharCode.apply(null, b.subarray(i, i + 0x8000));
    return btoa(s);
  },
  unb64(s) { const r = atob(s); const b = new Uint8Array(r.length); for (let i = 0; i < r.length; i++) b[i] = r.charCodeAt(i); return b; },
  rand(n) { return crypto.getRandomValues(new Uint8Array(n)); },
  supported() { return !!(window.crypto && crypto.subtle && window.indexedDB); },

  db() {
    return new Promise((res, rej) => {
      const r = indexedDB.open("aman-chat", 1);
      r.onupgradeneeded = () => r.result.createObjectStore("keys");
      r.onsuccess = () => res(r.result);
      r.onerror = () => rej(r.error);
    });
  },
  async idbGet(k) { const d = await this.db(); return new Promise((res, rej) => { const q = d.transaction("keys").objectStore("keys").get(k); q.onsuccess = () => res(q.result); q.onerror = () => rej(q.error); }); },
  async idbPut(k, v) { const d = await this.db(); return new Promise((res, rej) => { const tx = d.transaction("keys", "readwrite"); tx.objectStore("keys").put(v, k); tx.oncomplete = () => res(); tx.onerror = () => rej(tx.error); }); },

  /** This browser's key pair (made once), published for the signed-in login. */
  async ensure() {
    if (this.keyId && this.keyId.token === store.token) return this.keyId.id;
    if (!this.id) {
      let id = await this.idbGet("identity");
      if (!id) {
        const kp = await crypto.subtle.generateKey({ name: "ECDH", namedCurve: "P-256" }, false, ["deriveBits"]);
        id = { priv: kp.privateKey, pub: this.b64(await crypto.subtle.exportKey("spki", kp.publicKey)) };
        await this.idbPut("identity", id);
      }
      this.id = id;
    }
    const r = await api("PUT", "/chat/key", { public_key: this.id.pub });
    this.keyId = { token: store.token, id: r.key_id };
    return r.key_id;
  },

  async wrapKey(priv, pubB64, keyId) {
    const pub = await crypto.subtle.importKey("spki", this.unb64(pubB64), { name: "ECDH", namedCurve: "P-256" }, false, []);
    const shared = await crypto.subtle.deriveBits({ name: "ECDH", public: pub }, priv, 256);
    const ikm = await crypto.subtle.importKey("raw", shared, "HKDF", false, ["deriveKey"]);
    return crypto.subtle.deriveKey({ name: "HKDF", hash: "SHA-256", salt: new Uint8Array(32), info: this.enc.encode(this.V + " wrap|" + keyId) },
      ikm, { name: "AES-GCM", length: 256 }, false, ["encrypt", "decrypt"]);
  },

  async encrypt(conv, payload, recipients) {
    const raw = this.rand(32), iv = this.rand(12);
    const k = await crypto.subtle.importKey("raw", raw, "AES-GCM", false, ["encrypt"]);
    const body = await crypto.subtle.encrypt({ name: "AES-GCM", iv, additionalData: this.enc.encode(this.V + "|" + conv) }, k, this.enc.encode(JSON.stringify(payload)));
    const eph = await crypto.subtle.generateKey({ name: "ECDH", namedCurve: "P-256" }, true, ["deriveBits"]);
    const keys = {};
    for (const r of recipients) {
      const wk = await this.wrapKey(eph.privateKey, r.public_key, r.key_id);
      const wiv = this.rand(12);
      const w = new Uint8Array(await crypto.subtle.encrypt({ name: "AES-GCM", iv: wiv }, wk, raw));
      const out = new Uint8Array(12 + w.length); out.set(wiv); out.set(w, 12);
      keys[r.key_id] = this.b64(out);
    }
    const ephPub = this.b64(await crypto.subtle.exportKey("spki", eph.publicKey));
    return { conv, header: { v: 1, eph: ephPub, iv: this.b64(iv) }, body: this.b64(body), keys };
  },

  async decrypt(m) {
    const keyId = await this.ensure();
    const w = this.unb64(m.key);
    const wk = await this.wrapKey(this.id.priv, m.header.eph, keyId);
    const raw = await crypto.subtle.decrypt({ name: "AES-GCM", iv: w.slice(0, 12) }, wk, w.slice(12));
    const k = await crypto.subtle.importKey("raw", raw, "AES-GCM", false, ["decrypt"]);
    const plain = await crypto.subtle.decrypt({ name: "AES-GCM", iv: this.unb64(m.header.iv), additionalData: this.enc.encode(this.V + "|" + m.conv) }, k, this.unb64(m.body));
    return JSON.parse(this.dec.decode(plain));
  },

  async encryptFile(buf) {
    const raw = this.rand(32), iv = this.rand(12);
    const k = await crypto.subtle.importKey("raw", raw, "AES-GCM", false, ["encrypt"]);
    const c = new Uint8Array(await crypto.subtle.encrypt({ name: "AES-GCM", iv }, k, buf));
    const out = new Uint8Array(12 + c.length); out.set(iv); out.set(c, 12);
    return { data: out, key: this.b64(raw) };
  },

  async decryptFile(buf, keyB64) {
    const b = new Uint8Array(buf);
    const k = await crypto.subtle.importKey("raw", this.unb64(keyB64), "AES-GCM", false, ["decrypt"]);
    return crypto.subtle.decrypt({ name: "AES-GCM", iv: b.slice(0, 12) }, k, b.slice(12));
  },
};

const Chat = {
  conv: null, msgs: [], list: null, me: null, receipts: [], urls: [], plain: new Map(), files: new Map(), unread: 0, busy: Promise.resolve(),
  MAX: 50 * 1024 * 1024,

  /** A live notice from the WebSocket hub ({t:"chat", conv, seq, from, deleted?}). */
  onNotice(m) {
    if (this.conv === m.conv && document.body.contains(this.list)) { this.refresh(m.deleted); this.loadScheduled(); return; }
    if (!m.deleted && m.sender !== this.me) {
      toast(t("chat_new_from", { name: m.from || "" })); this.badge();
      if (m.seq) api("POST", "/chat/delivered", { conv: m.conv, seq: m.seq }).catch(() => {});  // the sender's second tick
    }
  },

  /** Someone received or read messages ({t:"chat_receipt", conv}). */
  async onReceipt(m) {
    if (this.conv !== m.conv || !document.body.contains(this.list)) return;
    try { this.receipts = (await api("GET", `/chat/receipts?conv=${encodeURIComponent(m.conv)}`)).receipts; } catch (_) { return; }
    await this.draw(true);
  },

  /** One tick: sent; two: everyone's app has it; two green: everyone read it. */
  tick(m) {
    const others = this.receipts.filter(r => r.member !== m.sender);
    if (!others.length) return "sent";
    if (others.every(r => r.read >= m.seq)) return "read";
    if (others.every(r => r.delivered >= m.seq)) return "delivered";
    return "sent";
  },

  info(m) {
    const others = this.receipts.filter(r => r.member !== m.sender);
    const rows = others.length ? others.map(r => {
      const st = r.read >= m.seq ? "read" : r.delivered >= m.seq ? "delivered" : "waiting";
      return h("div", { class: "row between", "data-receipt": r.name },
        h("strong", null, r.name || "—"),
        h("span", { class: "tick " + st }, (st === "waiting" ? "✓ " : "✓✓ ") + t("chat_tick_" + st)));
    }) : [h("p", { class: "muted" }, t("chat_info_none"))];
    const dlg = h("dialog", { class: "card", "data-chat-info": "" }, h("h2", null, t("chat_info")), ...rows,
      h("div", { class: "row", style: "margin-top:12px" }, h("button", { onclick: () => { dlg.close(); dlg.remove(); } }, t("ok"))));
    document.body.append(dlg);
    dlg.showModal();
  },

  async badge() {
    try {
      const r = await api("GET", "/chat/conversations");
      this.me = r.me;
      this.unread = r.conversations.reduce((a, c) => a + c.unread, 0);
    } catch (_) { return; }
    const b = document.querySelector('[data-nav="messages"]');
    if (b) b.textContent = t("nav_messages") + (this.unread ? ` (${this.unread})` : "");
  },

  title(c) { return c.id === "family" ? t("chat_family") : c.title; },

  async viewList() {
    render(shell("messages", loading()));
    const r = await api("GET", "/chat/conversations");
    this.me = r.me;
    render(shell("messages",
      h("h1", null, t("nav_messages")),
      h("p", { class: "muted" }, t("chat_e2e")),
      h("div", { class: "list" }, r.conversations.map(c =>
        h("button", { class: "card chat-row", onclick: () => go("#/chat/" + c.id), "data-conv": c.id },
          c.id === "family" ? h("span", { class: "ph", style: "width:46px;height:46px;background:var(--grad)" }, "👪")
            : photoEl({ id: c.id.slice(6), photo: c.photo, name: c.title, avatar: c.avatar }, 46),
          h("div", { style: "flex:1" }, h("b", null, this.title(c)),
            h("div", { class: "muted" }, c.id === "family" ? t("chat_family_sub") : t("chat_with_sub", { name: this.title(c) }))),
          c.unread ? h("span", { class: "badge" }, String(c.unread)) : null)))));
    this.badge();
  },

  async view(conv) {
    this.cleanup();
    this.conv = conv;
    this.msgs = [];
    if (!ChatCrypto.supported()) { render(shell("messages", h("div", { class: "card" }, t("chat_no_browser")))); return; }
    render(shell("messages", loading()));
    await ChatCrypto.ensure();
    let name = t("chat_family"), child = null;
    if (conv !== "family") { child = await api("GET", "/children/" + conv.slice(6)); name = child.name; }
    this.list = h("div", { class: "chat-list", "data-chat-list": conv });
    const text = h("textarea", { rows: 1, placeholder: t("chat_placeholder"), "data-chat-input": "", maxLength: 4000 });
    const file = h("input", { type: "file", multiple: true, hidden: true, "data-chat-file": "" });
    // Camera on phones and tablets (a computer offers its file picker instead).
    const cam = h("input", { type: "file", accept: "image/*,video/*", capture: "environment", hidden: true, "data-chat-camera": "" });
    this.waitBar = h("button", { class: "ghost sched-bar", hidden: true, "data-chat-scheduled": "", onclick: () => this.showScheduled() });
    const status = h("div", { class: "muted chat-status" });
    const sendNow = async () => {
      const files = [...file.files, ...cam.files];
      if (!text.value.trim() && !files.length) return;
      if (files.some(f => f.size > this.MAX - 64)) { toast(t("chat_too_large")); return; }
      sendBtn.disabled = true;
      try {
        await this.send(text.value.trim(), files, (n, total) => { status.textContent = t("chat_uploading", { n, total }); });
        text.value = ""; file.value = ""; cam.value = "";
      } catch (e) { toast(errText(e)); }
      status.textContent = ""; sendBtn.disabled = false; text.focus();
    };
    const sendBtn = h("button", { class: "pri", onclick: sendNow, "data-chat-send": "" }, t("chat_send"));
    text.addEventListener("keydown", e => { if (e.key === "Enter" && !e.shiftKey) { e.preventDefault(); sendNow(); } });
    file.addEventListener("change", () => { if (file.files.length) sendNow(); });
    cam.addEventListener("change", () => { if (cam.files.length) sendNow(); });
    render(shell("messages",
      h("div", { class: "row between chat-head" },
        h("div", { class: "row" },
          child ? photoEl(child, 44) : h("span", { class: "ph", style: "width:44px;height:44px;background:var(--grad)" }, "👪"),
          h("h1", { style: "margin:0" }, conv === "family" ? t("chat_family") : name)),
        h("div", { class: "row" },
          // like a messenger: call straight from the conversation
          child && h("button", { class: "qa-mini", title: t("call_voice"), "aria-label": t("call_voice"), "data-chat-call": "voice",
            onclick: () => Call.start(child.id, child.name, false) }, "📞"),
          child && h("button", { class: "qa-mini", title: t("call_video"), "aria-label": t("call_video"), "data-chat-call": "video",
            onclick: () => Call.start(child.id, child.name, true) }, "🎥"),
          h("button", { class: "ghost", onclick: () => go("#/chat") }, t("nav_messages")))),
      h("p", { class: "muted" }, t("chat_e2e")),
      this.waitBar,
      h("div", { class: "card chat" }, this.list,
        status,
        h("div", { class: "chat-compose" },
          h("button", { class: "ghost", title: t("chat_attach"), "aria-label": t("chat_attach"), onclick: () => file.click() }, "📎"),
          h("button", { class: "ghost", title: t("chat_camera"), "aria-label": t("chat_camera"), onclick: () => cam.click() }, "📷"),
          h("button", { class: "ghost", title: t("chat_schedule"), "aria-label": t("chat_schedule"), "data-chat-schedule": "",
            onclick: () => this.scheduleDialog(text) }, "⏰"),
          file, cam, text, sendBtn))));
    await this.refresh();
    this.loadScheduled();
    text.focus();
  },

  /** Reminders a parent wrote to be sent later. */
  async loadScheduled() {
    const conv = this.conv;
    let r;
    try { r = await api("GET", "/chat/scheduled?conv=" + encodeURIComponent(conv)); } catch (_) { return; }
    if (conv !== this.conv) return;
    this.waiting = [];
    for (const s of r.scheduled) this.waiting.push({ s, p: await this.open({ ...s, deleted: false }) });
    this.waitBar.hidden = !this.waiting.length;
    this.waitBar.textContent = "⏰ " + t("chat_scheduled_n", { n: this.waiting.length });
  },

  showScheduled() {
    const fmt = s => new Date(s.send_at * 1000).toLocaleString(LANG, { dateStyle: "medium", timeStyle: "short" });
    const dlg = h("dialog", { class: "card", "data-scheduled-list": "" }, h("h2", null, t("chat_scheduled_title")),
      ...this.waiting.map(({ s, p }) => h("div", { class: "row between", style: "padding:6px 0" },
        h("div", null, h("div", { class: "muted" }, fmt(s)), h("div", { dir: "auto" }, p.state === "ok" ? p.text : t("chat_unreadable"))),
        h("button", { class: "bad", onclick: async () => {
          try { await api("DELETE", "/chat/scheduled/" + s.id); } catch (e) { toast(errText(e)); }
          dlg.close(); dlg.remove(); this.loadScheduled();
        } }, t("cancel")))),
      h("div", { class: "row", style: "margin-top:12px" }, h("button", { onclick: () => { dlg.close(); dlg.remove(); } }, t("ok"))));
    document.body.append(dlg);
    dlg.showModal();
  },

  scheduleDialog(textEl) {
    const soon = new Date(Date.now() + 3600e3); soon.setMinutes(0, 0, 0);
    const pad = n => String(n).padStart(2, "0");
    const body = h("textarea", { rows: 3, maxLength: 4000, placeholder: t("chat_placeholder"), "data-schedule-text": "" });
    body.value = textEl.value.trim();
    const when = h("input", { type: "datetime-local", required: true, "data-schedule-at": "",
      value: `${soon.getFullYear()}-${pad(soon.getMonth() + 1)}-${pad(soon.getDate())}T${pad(soon.getHours())}:00` });
    const close = () => { dlg.close(); dlg.remove(); };
    const dlg = h("dialog", { class: "card", "data-schedule-dialog": "" }, h("h2", null, t("chat_schedule")),
      h("p", { class: "muted" }, t("chat_schedule_hint")), body, h("label", { class: "f" }, t("chat_schedule_time"), when),
      h("div", { class: "row", style: "margin-top:12px" },
        h("button", { class: "pri", "data-schedule-ok": "", onclick: async () => {
          const at = Math.floor(new Date(when.value).getTime() / 1000);
          if (!body.value.trim()) return;
          if (!(at > Date.now() / 1000 + 30)) { toast(t("chat_schedule_past")); return; }
          try {
            await ChatCrypto.ensure();
            const rec = (await api("GET", "/chat/recipients?conv=" + encodeURIComponent(this.conv))).keys;
            const msg = await ChatCrypto.encrypt(this.conv, { text: body.value.trim(), files: [] }, rec);
            msg.files = [];
            await api("POST", "/chat/scheduled", { send_at: at, message: msg });
            if (textEl.value.trim() === body.value.trim()) textEl.value = "";
            close(); toast(t("chat_scheduled_ok")); this.loadScheduled();
          } catch (e) { toast(errText(e)); }
        } }, t("chat_schedule_ok")),
        h("button", { onclick: close }, t("cancel"))));
    document.body.append(dlg);
    dlg.showModal();
  },

  cleanup() { this.urls.forEach(u => URL.revokeObjectURL(u)); this.urls = []; this.plain.clear(); this.files.clear(); },

  /** One refresh at a time: a live notice and our own send can arrive together. */
  refresh(deletedId) {
    this.busy = this.busy.then(() => this.refreshNow(deletedId)).catch(() => {});
    return this.busy;
  },

  async refreshNow(deletedId) {
    const conv = this.conv;
    const last = this.msgs.length ? this.msgs[this.msgs.length - 1].seq : 0;
    if (deletedId) { const m = this.msgs.find(x => x.id === deletedId); if (m) { m.deleted = true; m.body = null; } }
    const r = await api("GET", `/chat/messages?conv=${encodeURIComponent(conv)}${last ? "&after=" + last : ""}`);
    if (conv !== this.conv) return;
    if (r.receipts) this.receipts = r.receipts;
    const have = new Set(this.msgs.map(m => m.id));
    this.msgs.push(...r.messages.filter(m => !have.has(m.id)));
    await this.draw();
    const top = this.msgs[this.msgs.length - 1];
    if (top) api("POST", "/chat/read", { conv, seq: top.seq }).then(() => this.badge()).catch(() => {});
  },

  async earlier() {
    const r = await api("GET", `/chat/messages?conv=${encodeURIComponent(this.conv)}&before=${this.msgs[0].seq}`);
    this.msgs.unshift(...r.messages);
    await this.draw(true);
  },

  async open(m) {
    if (this.plain.has(m.id)) return this.plain.get(m.id);
    let p;
    if (m.deleted) p = { state: "deleted" };
    else if (!m.key) p = { state: "unreadable" };
    else { try { p = { state: "ok", ...(await ChatCrypto.decrypt(m)) }; } catch (_) { p = { state: "broken" }; } }
    this.plain.set(m.id, p);
    return p;
  },

  async draw(keepScroll) {
    const list = this.list;
    const atBottom = list.scrollHeight - list.scrollTop - list.clientHeight < 80;
    const nodes = [];
    if (this.msgs.length >= 50) nodes.push(h("button", { class: "ghost", onclick: () => this.earlier() }, t("chat_load_earlier")));
    if (!this.msgs.length) nodes.push(h("p", { class: "muted", style: "text-align:center" }, t("chat_empty")));
    for (const m of this.msgs) {
      const p = await this.open(m);
      const mine = m.sender === this.me;
      const parts = [];
      if (!mine) parts.push(h("div", { class: "who" }, m.sender_name));
      if (p.state === "ok") {
        if (p.text) parts.push(h("div", { class: "txt", dir: "auto" }, p.text));
        for (const f of p.files || []) parts.push(this.attachment(f));
      } else parts.push(h("div", { class: "muted" }, t("chat_" + p.state)));
      const tk = mine && !m.deleted ? this.tick(m) : null;
      parts.push(h("div", { class: "when" }, new Date(m.created * 1000).toLocaleString(LANG, { hour: "2-digit", minute: "2-digit", day: "numeric", month: "short" }),
        tk ? h("button", { class: "link tick " + tk, "data-tick": tk, title: t("chat_tick_" + tk), onclick: () => this.info(m) }, tk === "sent" ? "✓" : "✓✓") : null,
        !mine && !m.deleted && ME_ROLE_PARENT ? h("button", { class: "link", title: t("chat_info"), onclick: () => this.info(m) }, "ⓘ") : null,
        !m.deleted && (mine || ME_ROLE_PARENT) ? h("button", { class: "link", title: t("chat_delete"), onclick: () => this.remove(m) }, "✕") : null));
      nodes.push(h("div", { class: "bubble" + (mine ? " mine" : ""), "data-msg": m.id, "data-state": p.state }, parts));
    }
    list.replaceChildren(...nodes);
    if (!keepScroll && (atBottom || list.scrollTop === 0)) list.scrollTop = list.scrollHeight;
  },

  attachment(f) {
    const kind = (f.mime || "").startsWith("image/") ? "image" : (f.mime || "").startsWith("video/") ? "video" : "file";
    const box = h("div", { class: "att", "data-att": kind }, h("span", { class: "muted" }, (kind === "image" ? "🖼 " : kind === "video" ? "🎞 " : "📄 ") + (f.name || t("chat_file"))));
    const load = () => {
      if (!this.files.has(f.id)) this.files.set(f.id, fetchPlain().catch(e => { this.files.delete(f.id); throw e; }));
      return this.files.get(f.id);
    };
    const fetchPlain = async () => {
      const res = await fetch(API + "/chat/files/" + encodeURIComponent(f.id), { headers: { Authorization: "Bearer " + store.token } });
      if (!res.ok) throw new Error("file");
      const plain = await ChatCrypto.decryptFile(await res.arrayBuffer(), f.key);
      const url = URL.createObjectURL(new Blob([plain], { type: f.mime || "application/octet-stream" }));
      this.urls.push(url);
      return url;
    };
    if (kind === "image") load().then(u => box.replaceChildren(h("img", { src: u, alt: f.name || "", onclick: () => window.open(u) }))).catch(() => {});
    else if (kind === "video") load().then(u => box.replaceChildren(h("video", { src: u, controls: true, preload: "metadata" }))).catch(() => {});
    else box.append(" ", h("button", { class: "link", onclick: async () => { const u = await load(); h("a", { href: u, download: f.name || "file" }).click(); } }, "⬇"));
    return box;
  },

  async remove(m) {
    if (!(await confirmBox(t("chat_delete_q"), true))) return;
    await api("DELETE", "/chat/messages/" + m.id);
    m.deleted = true; this.plain.delete(m.id);
    await this.draw(true);
  },

  async send(text, files, progress) {
    const conv = this.conv;
    await ChatCrypto.ensure();
    const sent = [];
    let n = 0;
    for (const f of files) {
      progress(++n, files.length);
      const { data, key } = await ChatCrypto.encryptFile(await f.arrayBuffer());
      const res = await fetch(`${API}/chat/files?conv=${encodeURIComponent(conv)}`, {
        method: "POST", headers: { Authorization: "Bearer " + store.token, "Content-Type": "application/octet-stream" }, body: data });
      if (!res.ok) { let d = null; try { d = await res.json(); } catch (_) {} throw new ApiError(res.status, (d && d.detail) || "error"); }
      const up = await res.json();
      sent.push({ id: up.id, key, name: f.name.slice(0, 200), mime: f.type || "application/octet-stream", size: f.size });
    }
    const rec = (await api("GET", "/chat/recipients?conv=" + encodeURIComponent(conv))).keys;
    const body = await ChatCrypto.encrypt(conv, { text, files: sent }, rec);
    body.files = sent.map(f => f.id);
    let m;
    try { m = await api("POST", "/chat/messages", body); }
    catch (e) {
      if (e.code !== "no_key") throw e;
      ChatCrypto.keyId = null; await ChatCrypto.ensure();
      m = await api("POST", "/chat/messages", body);
    }
    this.plain.set(m.id, { state: "ok", text, files: sent });
    if (conv === this.conv && !this.msgs.some(x => x.id === m.id)) { await this.refresh(); }
  },
};

// Parents may delete any message in the family; the web dashboard is for parents only.
const ME_ROLE_PARENT = true;
