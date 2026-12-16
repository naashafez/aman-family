/* AMAN FAMILY - voice and video calls from the web dashboard (WebRTC in the browser).
   Same signalling as the phones: one WebSocket to /v1/calls/ws, JSON messages with a "t" field. */
"use strict";

const Call = {
  ws: null, ready: false, retry: 2000, timer: null, queued: null,
  s: null,          // {phase, id, name, video, since, reason, muted, camOff}
  pc: null, local: null, remote: null, ice: [], pending: [], remoteSet: false, el: null, tick: null,

  connect() {
    if (this.ws || !store.token) return;
    const ws = new WebSocket((location.protocol === "https:" ? "wss://" : "ws://") + location.host + "/v1/calls/ws");
    this.ws = ws;
    ws.onopen = () => ws.send(JSON.stringify({ t: "auth", token: store.token }));
    ws.onmessage = e => { try { this.onMessage(JSON.parse(e.data)); } catch (_) { /* ignore bad frames */ } };
    ws.onclose = () => {
      if (this.ws !== ws) return;
      this.ws = null; this.ready = false;
      if (this.s && ["outgoing", "incoming", "connecting"].includes(this.s.phase)) this.finish("network");
      if (store.token) { clearTimeout(this.timer); this.timer = setTimeout(() => this.connect(), this.retry); this.retry = Math.min(this.retry * 2, 60000); }
    };
  },

  close() { const ws = this.ws; this.ws = null; this.ready = false; if (ws) ws.close(); },

  send(m) { if (this.ws && this.ready) this.ws.send(JSON.stringify(m)); },

  onMessage(m) {
    const s = this.s;
    switch (m.t) {
      case "ready":
        this.ready = true; this.retry = 2000;
        if (this.queued) { this.send(this.queued); this.queued = null; }
        break;
      case "chat":
        if (typeof Chat !== "undefined") Chat.onNotice(m);
        break;
      case "chat_receipt":
        if (typeof Chat !== "undefined") Chat.onReceipt(m);
        break;
      case "location":
        if (typeof Loc !== "undefined") Loc.onNotice(m);
        break;
      case "calling":
        if (s && s.phase === "outgoing") { s.id = m.call; this.ice = m.ice || []; s.reach = m.reach; this.draw(); }
        break;
      case "ringing":
        if (s && s.phase === "outgoing" && s.id === m.call) { s.ringing = true; this.draw(); }
        break;
      case "ring":
        if (s && s.phase !== "ended") { if (s.id !== m.call) this.ws.send(JSON.stringify({ t: "decline", call: m.call })); return; }
        this.ice = m.ice || [];
        this.s = { phase: "incoming", id: m.call, name: (m.from && m.from.name) || "", video: !!m.video };
        this.ws.send(JSON.stringify({ t: "ringing", call: m.call }));
        this.draw();
        break;
      case "accepted":
        if (s && s.phase === "outgoing" && s.id === m.call) {
          s.phase = "connecting"; this.draw();
          this.startPeer().then(() => this.offer()).catch(() => this.hangup("failed"));
        }
        break;
      case "signal":
        if (s && s.id === m.call) this.onSignal(m.data || {}).catch(() => {});
        break;
      case "ended":
        if (s && s.id === m.call) this.finish(m.reason || "hangup");
        break;
      case "error":
        if (m.code === "unauthorized") { this.ws.onclose = null; this.close(); return; }
        if (s && s.phase === "outgoing") this.finish(m.code);
        break;
    }
  },

  /* mode: "call", "listen" (hear around the child) or "watch" (see the child's camera); the child must allow it */
  async start(childId, name, video, mode = "call") {
    if (this.s && this.s.phase !== "ended") return;
    const v = video || mode === "watch";
    this.s = { phase: "outgoing", id: null, name, video: v, mode, muted: mode === "listen" };
    this.draw();
    try { await this.media(v && mode === "call"); } catch (_) { this.finish("mic_denied"); return; }
    if (this.s.muted) this.local.getAudioTracks().forEach(t => t.enabled = false);
    const m = { t: "call", to: childId, video: v, mode };
    this.connect();
    if (this.ready) this.send(m); else this.queued = m;
  },

  async accept() {
    const s = this.s;
    if (!s || s.phase !== "incoming") return;
    s.phase = "connecting"; this.draw();
    try { await this.media(s.video); } catch (_) { this.send({ t: "decline", call: s.id }); this.finish("mic_denied"); return; }
    await this.startPeer();
    this.send({ t: "accept", call: s.id });
  },

  decline() {
    const s = this.s;
    if (!s || s.phase !== "incoming") return;
    this.send({ t: "decline", call: s.id });
    this.finish("declined_by_me");
  },

  hangup(reason = "hangup_by_me") {
    const s = this.s;
    if (!s || s.phase === "ended") return;
    if (s.id) this.send({ t: "hangup", call: s.id });
    this.queued = null;
    this.finish(reason);
  },

  async media(video) {
    if (this.local) return;
    this.local = await navigator.mediaDevices.getUserMedia({ audio: true, video: video ? { width: 640, height: 480 } : false });
  },

  async startPeer() {
    const pc = new RTCPeerConnection({ iceServers: this.ice });
    this.pc = pc; this.pending = []; this.remoteSet = false;
    this.local.getTracks().forEach(tr => pc.addTrack(tr, this.local));
    if (this.s.mode === "watch") pc.addTransceiver("video", { direction: "recvonly" });
    pc.onicecandidate = e => {
      if (e.candidate && this.s) this.send({ t: "signal", call: this.s.id, data: e.candidate.toJSON() });
    };
    pc.ontrack = e => { this.remote = e.streams[0] || new MediaStream([e.track]); this.draw(); };
    pc.onconnectionstatechange = () => {
      if (pc.connectionState === "connected" && this.s && this.s.phase === "connecting") {
        this.s.phase = "active"; this.s.since = Date.now(); this.draw();
      } else if (pc.connectionState === "failed") this.hangup("failed");
    };
  },

  async offer() {
    const o = await this.pc.createOffer({ offerToReceiveAudio: true, offerToReceiveVideo: !!this.s.video });
    await this.pc.setLocalDescription(o);
    this.send({ t: "signal", call: this.s.id, data: { type: o.type, sdp: o.sdp } });
  },

  async onSignal(d) {
    const pc = this.pc;
    if (!pc) return;
    if (d.type === "offer" || d.type === "answer") {
      await pc.setRemoteDescription({ type: d.type, sdp: d.sdp });
      this.remoteSet = true;
      for (const c of this.pending.splice(0)) await pc.addIceCandidate(c).catch(() => {});
      if (d.type === "offer") {
        const a = await pc.createAnswer();
        await pc.setLocalDescription(a);
        this.send({ t: "signal", call: this.s.id, data: { type: a.type, sdp: a.sdp } });
      }
    } else if (d.candidate) {
      const c = { candidate: d.candidate, sdpMid: d.sdpMid ?? "0", sdpMLineIndex: d.sdpMLineIndex ?? 0 };
      if (this.remoteSet) await pc.addIceCandidate(c).catch(() => {}); else this.pending.push(c);
    }
  },

  toggleMute() { if (!this.local) return; this.s.muted = !this.s.muted; this.local.getAudioTracks().forEach(t => t.enabled = !this.s.muted); this.draw(); },
  toggleCam() { if (!this.local) return; this.s.camOff = !this.s.camOff; this.local.getVideoTracks().forEach(t => t.enabled = !this.s.camOff); this.draw(); },

  finish(reason) {
    if (this.pc) { this.pc.close(); this.pc = null; }
    if (this.local) { this.local.getTracks().forEach(t => t.stop()); this.local = null; }
    this.remote = null;
    if (!this.s) return;
    const id = this.s.id;
    this.s.phase = "ended"; this.s.reason = reason;
    this.draw();
    setTimeout(() => { if (this.s && this.s.phase === "ended" && this.s.id === id) { this.s = null; this.draw(); } }, 2500);
  },

  status() {
    const s = this.s;
    if (s.phase === "outgoing") {
      const oneWay = s.mode && s.mode !== "call";
      if (s.ringing) return t(oneWay ? "ask_waiting" : "call_ringing");
      if (s.reach === 0) return t("call_unreachable");
      return t("call_calling");
    }
    if (s.phase === "incoming") return t(s.video ? "call_incoming_video" : "call_incoming");
    if (s.phase === "connecting") return t("call_connecting");
    if (s.phase === "active") { const x = Math.max(0, Math.floor((Date.now() - s.since) / 1000)); return Math.floor(x / 60) + ":" + String(x % 60).padStart(2, "0"); }
    const map = { busy: "call_busy", no_device: "call_no_device", no_answer: "call_no_answer", declined: "call_declined",
      network: "call_failed", failed: "call_failed", disconnected: "call_failed", mic_denied: "call_mic_denied" };
    return t(map[s.reason] || "call_ended");
  },

  draw() {
    clearInterval(this.tick);
    if (!this.s) { if (this.el) { this.el.remove(); this.el = null; } return; }
    const s = this.s;
    const btn = (label, cls, fn) => h("button", { class: cls, onclick: fn, "data-call": label }, t(label));
    const remote = h("video", { class: "remote", autoplay: true, playsInline: true });
    if (this.remote) remote.srcObject = this.remote;
    const local = h("video", { class: "local", autoplay: true, playsInline: true, muted: true });
    if (this.local && s.video) local.srcObject = this.local;
    const status = h("div", { class: "status", "data-call-status": s.phase }, this.status());
    const actions = s.phase === "incoming"
      ? [btn("call_decline", "bad", () => this.decline()), btn("call_accept", "pri", () => this.accept())]
      : s.phase === "ended" ? []
      : [btn("call_mute", s.muted ? "on" : "", () => this.toggleMute()),
         s.video && !oneWay && btn("call_camera", s.camOff ? "on" : "", () => this.toggleCam()),
         btn("call_hang_up", "bad", () => this.hangup())];
    const oneWay = s.mode && s.mode !== "call";
    const notice = oneWay && s.phase !== "ended" ? h("div", { class: "notice", "data-share-notice": s.mode },
      t(s.mode === "listen" ? "listening_to" : "watching", { name: s.name })) : null;
    const box = h("div", { class: "call" + (s.video && this.remote ? " has-video" : "") },
      s.video ? remote : (this.remote ? Object.assign(remote, { hidden: true }) : null),
      s.video && this.local ? local : null,
      h("div", { class: "info" }, h("div", { class: "name" }, s.name), status, notice),
      h("div", { class: "row actions" }, actions));
    if (this.el) this.el.replaceWith(box); else document.body.append(box);
    this.el = box;
    if (s.phase === "active") this.tick = setInterval(() => { status.textContent = this.status(); }, 1000);
  },
};
