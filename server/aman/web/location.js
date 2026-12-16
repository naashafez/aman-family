/* AMAN FAMILY - live location on an OpenStreetMap map.
   Positions are encrypted on the child's phone for the family's apps (conversation "loc:<child id>",
   same scheme as the chat), so this page decrypts them with this browser's own key. Safe places are
   encrypted the same way ("zones:<child id>") for the parents and the child's devices, which check
   arrivals and departures themselves. The server only ever stores ciphertext. */
"use strict";

const Loc = {
  map: null, layer: null, cid: null, zones: [], zoneVersion: 0,
  TILES: "https://tile.openstreetmap.org/{z}/{x}/{y}.png",

  onNotice(m) {
    if (m.reason === "sos") toast("🆘 " + t("loc_sos_toast"));
    if (document.querySelector("[data-loc-map]")) this.refresh();
  },

  async open(p) {
    if (!p.key || !p.body) return null;
    try { return await ChatCrypto.decrypt({ ...p, conv: "loc:" + p.child_id }); } catch (_) { return null; }
  },

  newMap(el) {
    if (this.map) { this.map.remove(); this.map = null; }
    const m = L.map(el, { zoomControl: true, attributionControl: true }).setView([24.7, 46.7], 4);
    L.tileLayer(this.TILES, { maxZoom: 19, attribution: "© OpenStreetMap" }).addTo(m);
    this.map = m;
    this.layer = L.layerGroup().addTo(m);
    return m;
  },

  pin(lat, lon, label, color) {
    return L.circleMarker([lat, lon], { radius: 9, color: "#fff", weight: 3, fillColor: color || "#0f766e", fillOpacity: 1 })
      .bindTooltip(label, { permanent: true, direction: "top", offset: [0, -10] });
  },

  /* ---- overview: every child's last known position */
  async view() {
    render(shell("location", loading()));
    if (!ChatCrypto.supported() || typeof L === "undefined") { render(shell("location", h("div", { class: "card" }, t("chat_no_browser")))); return; }
    await ChatCrypto.ensure();
    const kids = (await api("GET", "/family")).children || [];
    this.cid = null;
    const mapEl = h("div", { class: "loc-map", "data-loc-map": "all" });
    this.listEl = h("div", { class: "list", "data-loc-list": "" });
    render(shell("location",
      h("h1", null, t("nav_location")),
      h("p", { class: "muted" }, t("loc_e2e")),
      mapEl,
      h("div", { class: "row", style: "margin-top:12px" }, kids.map(k =>
        h("button", { onclick: () => this.locate(k.id), "data-locate": k.id }, "📍 " + t("loc_locate_now", { name: k.name })))),
      this.listEl));
    this.kids = Object.fromEntries(kids.map(k => [k.id, k.name]));
    this.newMap(mapEl);
    await this.refresh(true);
  },

  async refresh(fit) {
    if (this.cid) return this.history(fit);
    const r = await api("GET", "/location/latest");
    this.layer.clearLayers();
    const pts = [];
    const rows = [];
    let followAt = null;
    for (const p of r.points) {
      const d = await this.open(p);
      const name = (this.kids && this.kids[p.child_id]) || "";
      if (!d) { rows.push(this.row(p, name, null)); continue; }
      pts.push([d.lat, d.lon]);
      if (this.follow === p.child_id) followAt = [d.lat, d.lon];
      L.circle([d.lat, d.lon], { radius: Math.min(d.acc || 0, 2000), color: "#0f766e", weight: 1, fillOpacity: 0.08 }).addTo(this.layer);
      this.pin(d.lat, d.lon, name + " · " + ago(p.created), p.reason === "sos" ? "#dc2626" : null).addTo(this.layer);
      rows.push(this.row(p, name, d));
    }
    if (this.listEl) this.listEl.replaceChildren(...(rows.length ? rows : [h("div", { class: "card muted" }, t("loc_none"))]));
    if (followAt) this.map.setView(followAt, 17);
    else if (fit && pts.length) this.map.fitBounds(pts, { maxZoom: 16, padding: [40, 40] });
  },

  row(p, name, d) {
    return h("div", { class: "card loc-row", "data-loc-point": p.child_id },
      h("div", null,
        h("b", null, name), " · ", h("span", { class: "muted" }, p.device),
        p.reason === "sos" ? h("span", { class: "pill warn" }, "SOS") : null,
        p.reason === "battery" ? h("span", { class: "pill" }, "🔋") : null,
        h("div", { class: "muted" }, ago(p.created),
          d ? " · " + t("loc_accuracy", { m: Math.round(d.acc || 0) }) + (d.bat != null ? " · 🔋" + d.bat + "%" : "") : " · " + t("loc_locked_other"))),
      h("div", { class: "row" },
        d ? h("a", { class: "btn ghost", href: `https://www.openstreetmap.org/?mlat=${d.lat}&mlon=${d.lon}#map=17/${d.lat}/${d.lon}`, target: "_blank", rel: "noopener" }, t("loc_open_map")) : null,
        // Directions: on a phone this opens the maps app and starts the route to the child.
        d ? h("a", { class: "btn", "data-directions": p.child_id, href: `https://www.google.com/maps/dir/?api=1&destination=${d.lat},${d.lon}`, target: "_blank", rel: "noopener" }, "🧭 " + t("loc_directions")) : null,
        h("button", { onclick: () => go("#/map/" + p.child_id) }, t("loc_history"))));
  },

  async locate(cid) {
    this.follow = cid; // centre on this child now and when the fresh position arrives
    const r = await act(() => api("POST", "/location/locate", { child_id: cid }));
    this.refresh(false);
    toast(r.devices ? t("loc_asked") : t("loc_offline"));
  },

  /* ---- one child: route of a day, safe places, sharing settings */
  async viewChild(cid) {
    render(shell("location", loading()));
    if (!ChatCrypto.supported() || typeof L === "undefined") { render(shell("location", h("div", { class: "card" }, t("chat_no_browser")))); return; }
    await ChatCrypto.ensure();
    const c = await api("GET", "/children/" + cid);
    this.cid = cid;
    this.child = c;
    const today = new Date().toISOString().slice(0, 10);
    this.dayInput = h("input", { type: "date", value: today, max: today, onchange: () => this.history(true), "data-loc-day": "" });
    const mapEl = h("div", { class: "loc-map", "data-loc-map": cid });
    this.zoneList = h("div", { class: "list", "data-zone-list": "" });
    this.histInfo = h("p", { class: "muted", "data-loc-info": "" });
    const lp = c.policy.location || { enabled: true, interval_minutes: 15 };
    render(shell("location",
      h("div", { class: "row between" },
        h("h1", null, "📍 " + c.name),
        h("div", { class: "row" },
          h("button", { onclick: () => this.locate(cid), "data-locate": cid }, t("loc_locate")),
          h("button", { onclick: () => go("#/map") }, t("loc_all")))),
      h("div", { class: "row" }, h("label", null, t("loc_day") + " ", this.dayInput)),
      this.histInfo,
      mapEl,
      h("div", { class: "grid", style: "margin-top:12px" },
        h("div", { class: "card" },
          h("h2", null, t("loc_zones")),
          h("p", { class: "muted" }, t("loc_zones_help")),
          this.zoneList),
        h("div", { class: "card" },
          h("h2", null, t("loc_sharing")),
          h("label", { class: "row" },
            h("input", { type: "checkbox", checked: lp.enabled, "data-loc-enabled": "",
              onchange: e => this.savePolicy({ ...lp, enabled: e.target.checked }) }),
            t("loc_enabled")),
          h("label", null, t("loc_interval") + " ",
            h("select", { "data-loc-interval": "", onchange: e => this.savePolicy({ ...lp, interval_minutes: Number(e.target.value) }) },
              [5, 10, 15, 30, 60].map(n => h("option", { value: n, selected: n === lp.interval_minutes }, t("min_n", { n }))))),
          h("p", { class: "muted" }, t("loc_sharing_help"))))));
    this.newMap(mapEl);
    this.map.on("click", e => this.addZone(e.latlng));
    await this.loadZones();
    await this.history(true);
  },

  async savePolicy(lp) {
    const r = await savePolicy(this.child, { ...this.child.policy, location: lp });
    this.child.policy = r.policy;
  },

  async history(fit) {
    const day = this.dayInput.value;
    const since = Math.floor(new Date(day + "T00:00:00").getTime() / 1000);
    const r = await api("GET", `/location/history?child_id=${this.cid}&since=${since}&until=${since + 86400}&limit=2000`);
    this.layer.clearLayers();
    this.drawZones();
    const pts = [];
    let unreadable = 0, last = null;
    for (const p of r.points) {
      const d = await this.open(p);
      if (!d) { unreadable++; continue; }
      pts.push([d.lat, d.lon]);
      last = { p, d };
      if (p.reason === "sos") this.pin(d.lat, d.lon, "SOS " + fmtTime(p.created), "#dc2626").addTo(this.layer);
      else L.circleMarker([d.lat, d.lon], { radius: 4, color: "#0f766e", weight: 1, fillOpacity: 0.7 })
        .bindTooltip(fmtTime(p.created) + " · " + p.device).addTo(this.layer);
    }
    if (pts.length > 1) L.polyline(pts, { color: "#0f766e", weight: 3, opacity: 0.6 }).addTo(this.layer);
    if (last) this.pin(last.d.lat, last.d.lon, this.child.name + " · " + ago(last.p.created)).addTo(this.layer);
    this.histInfo.textContent = pts.length ? t("loc_points_n", { n: pts.length }) : t("loc_none_day");
    if (unreadable) this.histInfo.textContent += " · " + t("loc_unreadable_n", { n: unreadable });
    const all = pts.concat(this.zones.map(z => [z.lat, z.lon]));
    if (last && (this.follow === this.cid || fit)) this.map.setView([last.d.lat, last.d.lon], fit && this.follow !== this.cid ? 16 : 17);
    else if (fit && all.length) this.map.fitBounds(all, { maxZoom: 16, padding: [40, 40] });
  },

  /* ---- safe places */
  async loadZones() {
    const r = await api("GET", "/location/zones?child_id=" + this.cid);
    this.zones = []; this.zoneDoc = {};
    if (r.zones && r.zones.key) {
      try {
        this.zoneDoc = await ChatCrypto.decrypt({ ...r.zones, conv: "zones:" + this.cid });  // keeps the routes drawn in the app
        this.zones = this.zoneDoc.zones || [];
      } catch (_) { /* written for other apps */ }
      if (r.zones.stale && (this.zones.length || (this.zoneDoc.routes || []).length)) this.saveZones().catch(() => {});  // a new phone joined: seal them for it too
    }
    this.renderZones();
  },

  drawZones() {
    for (const z of this.zones) {
      L.circle([z.lat, z.lon], { radius: z.r, color: "#2563eb", weight: 2, fillOpacity: 0.1 }).bindTooltip((z.alarm ? "🔔 " : "🏠 ") + z.name).addTo(this.layer);
    }
    for (const r of (this.zoneDoc && this.zoneDoc.routes) || []) {
      L.polyline(r.points.map(p => [p.lat, p.lon]), { color: "#7c3aed", weight: 8, opacity: 0.4 }).bindTooltip("🛣️ " + r.name).addTo(this.layer);
    }
  },

  renderZones() {
    this.zoneList.replaceChildren(...(this.zones.length ? this.zones.map(z =>
      h("div", { class: "row between", "data-zone": z.name },
        h("span", null, "🏠 " + z.name + " · " + t("loc_radius_m", { m: z.r })),
        h("button", { class: "bad", onclick: async () => {
          if (!await confirmBox(t("loc_zone_delete", { name: z.name }), true)) return;
          this.zones = this.zones.filter(x => x !== z);
          await this.saveZones();
        } }, t("delete")))) : [h("p", { class: "muted" }, t("loc_no_zones"))]));
  },

  addZone(latlng) {
    const name = h("input", { maxLength: 40, required: true, placeholder: t("loc_zone_name_ph"), "data-zone-name": "" });
    const radius = h("select", { "data-zone-radius": "" }, [100, 200, 300, 500, 1000].map(m => h("option", { value: m, selected: m === 200 }, t("loc_radius_m", { m }))));
    modal(t("loc_zone_add"), h("div", null, h("label", null, t("loc_zone_name"), name), h("label", null, t("loc_radius"), radius)),
      close => [
        h("button", { onclick: close }, t("cancel")),
        h("button", { class: "pri", "data-zone-save": "", onclick: async () => {
          if (!name.value.trim()) { name.focus(); return; }
          this.zones.push({ id: ChatCrypto.b64(ChatCrypto.rand(9)), name: name.value.trim(), lat: +latlng.lat.toFixed(6), lon: +latlng.lng.toFixed(6), r: Number(radius.value), alarm: true });
          close();
          await this.saveZones();
        } }, t("save"))]);
    setTimeout(() => name.focus(), 50);
  },

  async saveZones() {
    const rec = (await api("GET", "/chat/recipients?conv=child:" + this.cid)).keys;
    const m = await ChatCrypto.encrypt("zones:" + this.cid, { ...(this.zoneDoc || {}), zones: this.zones }, rec);
    await act(() => api("PUT", "/location/zones", { child_id: this.cid, header: m.header, body: m.body, keys: m.keys }), t("saved"));
    this.renderZones();
    await this.history(false);
  },
};
