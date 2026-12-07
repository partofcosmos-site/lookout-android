(() => {
  'use strict';

  const APP_VERSION = '3.0.0';
  const LOOKOUT_API_BASE = 'https://lookout.hackclub.com/api/sessions';
  const LAPSE_API_BASE = 'https://api.lapse.hackclub.com';
  const HACKATIME_API_BASE = 'https://hackatime.hackclub.com/api/hackatime/v1';
  const CLIENT_INFO = `Lookout Web/${APP_VERSION} (PWA)`;
  const MAX_DIMENSION = 1280;
  const EXPORT_FPS = 30;
  const MAX_CLIP_BYTES = 8 * 1024 * 1024;
  const MAX_CLIP_FRAMES = 18;
  const DEFAULT_CLIP_INTERVAL_MS = 10_000;
  const MAX_LOCAL_FRAMES_RAM = 1800;
  const HACKATIME_STORAGE_KEY = 'lookout_hackatime_v3';

  class SessionConflictError extends Error {
    constructor(msg) { super(msg); this.name = 'SessionConflictError'; this.status = 409; }
  }

  function extractToken(raw) {
    if (!raw || typeof raw !== 'string') return '';
    const trimmed = raw.trim();
    if (!trimmed) return '';
    if (/^local-[A-Za-z0-9_-]{4,64}$/.test(trimmed)) return trimmed;
    const qp = trimmed.match(/[?&]token=([A-Za-z0-9_-]{16,128})/);
    if (qp) return qp[1];
    const seg = trimmed.match(/\/sessions\/([A-Za-z0-9_-]{16,128})/);
    if (seg) return seg[1];
    const scheme = trimmed.match(/^lookout:\/\/(?:session|record)\/([A-Za-z0-9_-]{16,128})/i);
    if (scheme) return scheme[1];
    if (/^[A-Za-z0-9_-]{16,128}$/.test(trimmed)) return trimmed;
    return '';
  }

  function extractPanelToken(panelUrl) {
    if (!panelUrl) return '';
    const m = String(panelUrl).match(/\/lookout\/panel\/([A-Za-z0-9_-]{16,128})/);
    return m ? m[1] : '';
  }

  class ClockOffset {
    constructor() { this.offsetMs = 0; this.samples = 0; }
    observe(serverMs, sentAtMs, recvAtMs) {
      if (!Number.isFinite(serverMs) || recvAtMs < sentAtMs) return;
      const midMs = sentAtMs + (recvAtMs - sentAtMs) / 2;
      const sample = serverMs - midMs;
      if (this.samples === 0 || Math.abs(sample - this.offsetMs) >= 10_000) {
        this.offsetMs = sample;
      } else {
        this.offsetMs = 0.75 * this.offsetMs + 0.25 * sample;
      }
      this.samples += 1;
    }
    observeIso(iso, sentAtMs, recvAtMs) {
      if (!iso) return;
      const ms = Date.parse(iso);
      if (Number.isFinite(ms)) this.observe(ms, sentAtMs, recvAtMs);
    }
    observeHttpDate(header, sentAtMs, recvAtMs) {
      if (!header) return;
      const ms = Date.parse(header);
      if (Number.isFinite(ms)) this.observe(ms, sentAtMs, recvAtMs);
    }
    isSignificant() { return Math.abs(this.offsetMs) >= 2000; }
    serverNowMs() { return Math.round(Date.now() + (this.isSignificant() ? this.offsetMs : 0)); }
    serverNowIso() { return new Date(this.serverNowMs()).toISOString(); }
  }

  class SessionTimerRatchet {
    constructor() { this.reset(); }
    reset() {
      this.intervalSeconds = 60;
      this.unboundedLocal = true;
      this.baseSeconds = 0;
      this.lastSyncMs = Date.now();
      this.active = false;
    }
    configure(intervalSeconds = 60, unboundedLocal = false) {
      this.intervalSeconds = Math.max(5, intervalSeconds);
      this.unboundedLocal = Boolean(unboundedLocal);
    }
    startTicking(nowMs = Date.now()) { this.lastSyncMs = nowMs; this.active = true; }
    onServerTrackedSeconds(serverTrackedSeconds, nowMs = Date.now()) {
      if (Number.isFinite(serverTrackedSeconds) && serverTrackedSeconds > this.baseSeconds) {
        this.baseSeconds = Math.floor(serverTrackedSeconds);
      }
      this.lastSyncMs = nowMs;
    }
    commitLocalProgress(nowMs = Date.now()) {
      const display = this.getDisplaySeconds(nowMs);
      if (display > this.baseSeconds) this.baseSeconds = display;
      this.lastSyncMs = nowMs;
      return this.baseSeconds;
    }
    onSessionInactive(finalServerTracked = null, nowMs = Date.now()) {
      const display = this.getDisplaySeconds(nowMs);
      if (display > this.baseSeconds) this.baseSeconds = display;
      if (Number.isFinite(finalServerTracked) && finalServerTracked > this.baseSeconds) {
        this.baseSeconds = Math.floor(finalServerTracked);
      }
      this.active = false;
    }
    getDisplaySeconds(nowMs = Date.now()) {
      if (!this.active) return this.baseSeconds;
      const elapsedS = Math.floor(Math.max(0, nowMs - this.lastSyncMs) / 1000);
      return this.unboundedLocal
        ? this.baseSeconds + elapsedS
        : this.baseSeconds + Math.min(this.intervalSeconds, elapsedS);
    }
    static formatDuration(totalSeconds) {
      const safe = Math.max(0, Math.floor(totalSeconds || 0));
      const h = Math.floor(safe / 3600);
      const m = Math.floor((safe % 3600) / 60);
      const s = safe % 60;
      const mm = String(m).padStart(2, '0');
      const ss = String(s).padStart(2, '0');
      return h > 0 ? `${h}:${mm}:${ss}` : `${mm}:${ss}`;
    }
  }

  async function withRetry(fn, maxAttempts = 3, initialBackoffMs = 1500) {
    let delayMs = initialBackoffMs;
    for (let attempt = 1; attempt <= maxAttempts; attempt++) {
      try {
        return await fn();
      } catch (err) {
        if (err instanceof SessionConflictError) throw err;
        const status = err && err.status;
        const retryable = !status || status === 408 || status === 429 || status >= 500;
        if (!retryable || attempt >= maxAttempts) throw err;
        await new Promise((r) => setTimeout(r, delayMs));
        delayMs *= 2;
      }
    }
  }

  class LookoutApiClient {
    constructor(clockOffset) { this.clock = clockOffset; }
    async _fetchJson(url, options = {}) {
      const sentAt = Date.now();
      const headers = Object.assign({ 'X-Lookout-Client': CLIENT_INFO }, options.headers || {});
      const resp = await fetch(url, Object.assign({}, options, { headers }));
      const recvAt = Date.now();
      this.clock.observeHttpDate(resp.headers.get('Date'), sentAt, recvAt);
      const text = await resp.text();
      let data = {};
      try { data = text ? JSON.parse(text) : {}; } catch (_) {}
      if (data && data.serverTime) this.clock.observeIso(data.serverTime, sentAt, recvAt);
      if (resp.status === 409) throw new SessionConflictError(data.error || 'Session already ended (409)');
      if (!resp.ok) {
        const err = new Error(data.error || `HTTP ${resp.status}`);
        err.status = resp.status;
        throw err;
      }
      return data;
    }
    getSession(token) { return withRetry(() => this._fetchJson(`${LOOKOUT_API_BASE}/${encodeURIComponent(token)}`)); }
    pauseSession(token) {
      return withRetry(() => this._fetchJson(`${LOOKOUT_API_BASE}/${encodeURIComponent(token)}/pause`, {
        method: 'POST', headers: { 'Content-Type': 'application/json' }, body: '{}'
      }));
    }
    resumeSession(token) {
      return withRetry(() => this._fetchJson(`${LOOKOUT_API_BASE}/${encodeURIComponent(token)}/resume`, {
        method: 'POST', headers: { 'Content-Type': 'application/json' }, body: '{}'
      }));
    }
    stopSession(token) {
      return withRetry(() => this._fetchJson(`${LOOKOUT_API_BASE}/${encodeURIComponent(token)}/stop`, {
        method: 'POST', headers: { 'Content-Type': 'application/json' }, body: '{}'
      }));
    }
    requestUploadUrl(token, capturedAtIso, format = null) {
      const params = new URLSearchParams();
      params.set('capturedAt', capturedAtIso);
      params.set('clientInfo', CLIENT_INFO);
      if (format) params.set('format', format);
      return withRetry(() => this._fetchJson(`${LOOKOUT_API_BASE}/${encodeURIComponent(token)}/upload-url?${params.toString()}`));
    }
    async uploadToR2(presignedUrl, blob, contentType) {
      return withRetry(async () => {
        const resp = await fetch(presignedUrl, { method: 'PUT', headers: { 'Content-Type': contentType }, body: blob });
        if (!resp.ok) { const err = new Error(`R2 upload failed (${resp.status})`); err.status = resp.status; throw err; }
      });
    }
    confirmScreenshot(token, { screenshotId, width, height, fileSize, isFinal = false, frameCount = null }) {
      const payload = { screenshotId, width, height, fileSize };
      if (Number.isInteger(frameCount) && frameCount >= 1) payload.frameCount = Math.min(600, frameCount);
      if (isFinal === true) payload.final = true;
      return withRetry(() => this._fetchJson(`${LOOKOUT_API_BASE}/${encodeURIComponent(token)}/screenshots`, {
        method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(payload)
      }));
    }
    async uploadFrameEndToEnd(token, frame, isFinal = false) {
      const meta = await this.requestUploadUrl(token, frame.capturedAtIso, null);
      await this.uploadToR2(meta.uploadUrl, frame.blob, 'image/jpeg');
      return this.confirmScreenshot(token, {
        screenshotId: meta.screenshotId, width: frame.width, height: frame.height, fileSize: frame.blob.size, isFinal
      });
    }
    async uploadClipWithJpegFallback(token, clip, fallbackFrame, isFinal = false) {
      if (clip && clip.blob && clip.blob.size > 0 && clip.blob.size <= MAX_CLIP_BYTES && clip.mime.startsWith('video/mp4')) {
        try {
          const meta = await this.requestUploadUrl(token, clip.capturedAtIso, 'mp4');
          if (meta.format !== 'mp4') { const err = new Error('Server downgraded clip'); err.status = 415; throw err; }
          await this.uploadToR2(meta.uploadUrl, clip.blob, 'video/mp4');
          const confirm = await this.confirmScreenshot(token, {
            screenshotId: meta.screenshotId, width: clip.width, height: clip.height,
            fileSize: clip.blob.size, frameCount: clip.frameCount, isFinal
          });
          return { confirm, usedClip: true };
        } catch (err) {
          if (err instanceof SessionConflictError) throw err;
        }
      }
      const confirm = await this.uploadFrameEndToEnd(token, fallbackFrame, isFinal);
      return { confirm, usedClip: false };
    }
  }

  class HackatimeClient {
    constructor() { this.cfg = this.load(); }
    load() {
      try {
        const raw = localStorage.getItem(HACKATIME_STORAGE_KEY);
        if (raw) return Object.assign({ apiKey: '', project: '', enabled: false, queue: [] }, JSON.parse(raw));
      } catch (_) {}
      return { apiKey: '', project: '', enabled: false, queue: [] };
    }
    save() { try { localStorage.setItem(HACKATIME_STORAGE_KEY, JSON.stringify(this.cfg)); } catch (_) {} }
    static extractApiKeyFromPaste(raw) {
      if (!raw) return '';
      const keyLine = raw.match(/api_key\s*=\s*([A-Za-z0-9_-]{16,128})/i);
      if (keyLine) return keyLine[1].trim();
      const uuid = raw.match(/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/i);
      if (uuid) return uuid[0];
      return raw.trim();
    }
    async fetchTodayStats(apiKey = this.cfg.apiKey) {
      if (!apiKey) return null;
      const resp = await fetch(`${HACKATIME_API_BASE}/users/current/statusbar/today`, {
        headers: { Authorization: `Bearer ${apiKey}` }
      });
      if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
      const json = await resp.json();
      return json?.data?.grand_total?.text || '0 secs';
    }
    enqueueHeartbeat(project) {
      if (!this.cfg.enabled || !this.cfg.apiKey) return;
      this.cfg.queue.push({
        entity: 'Lookout Web Studio', type: 'app', time: Math.floor(Date.now() / 1000),
        project: project || this.cfg.project || 'lookout-web', language: 'Web', category: 'coding',
        editor: 'Lookout Web', operating_system: navigator.platform || 'Web',
        plugin: `lookout-web/${APP_VERSION}`, is_write: false
      });
      if (this.cfg.queue.length > 500) this.cfg.queue = this.cfg.queue.slice(-500);
      this.save();
    }
    async flushQueue() {
      if (!this.cfg.apiKey || this.cfg.queue.length === 0) return { flushed: 0, remaining: this.cfg.queue.length };
      const batch = this.cfg.queue.slice(0, 100);
      const resp = await fetch(`${HACKATIME_API_BASE}/users/current/heartbeats.bulk`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${this.cfg.apiKey}`, 'Content-Type': 'application/json' },
        body: JSON.stringify(batch)
      });
      if (resp.status === 401 || resp.status === 403) throw new Error('Hackatime API key rejected');
      if (!resp.ok) throw new Error(`Sync deferred (${resp.status})`);
      this.cfg.queue = this.cfg.queue.slice(batch.length);
      this.save();
      return { flushed: batch.length, remaining: this.cfg.queue.length };
    }
  }

  const els = {
    previewVideo: document.getElementById('previewVideo'),
    stagePlaceholder: document.getElementById('stagePlaceholder'),
    recDot: document.getElementById('recDot'),
    elapsedLabel: document.getElementById('elapsedLabel'),
    modeBadge: document.getElementById('modeBadge'),
    frameCountLabel: document.getElementById('frameCountLabel'),
    clipBadge: document.getElementById('clipBadge'),
    wakeLockStatus: document.getElementById('wakeLockStatus'),
    srcCameraBtn: document.getElementById('srcCameraBtn'),
    srcScreenBtn: document.getElementById('srcScreenBtn'),
    flipCameraBtn: document.getElementById('flipCameraBtn'),
    sourceHint: document.getElementById('sourceHint'),
    cadenceHint: document.getElementById('cadenceHint'),
    speedGroup: document.getElementById('speedGroup'),
    tokenInput: document.getElementById('tokenInput'),
    toggleTokenBtn: document.getElementById('toggleTokenBtn'),
    verifyTokenBtn: document.getElementById('verifyTokenBtn'),
    cloudStatus: document.getElementById('cloudStatus'),
    recordBtn: document.getElementById('recordBtn'),
    pauseBtn: document.getElementById('pauseBtn'),
    exportBtn: document.getElementById('exportBtn'),
    publishLapseBtn: document.getElementById('publishLapseBtn'),
    statusBanner: document.getElementById('statusBanner'),
    clearFramesBtn: document.getElementById('clearFramesBtn'),
    hackatimeBtn: document.getElementById('hackatimeBtn'),
    oledDimBtn: document.getElementById('oledDimBtn'),
    aboutBtn: document.getElementById('aboutBtn'),
    oledOverlay: document.getElementById('oledOverlay'),
    oledTimer: document.getElementById('oledTimer'),
    oledWakeBtn: document.getElementById('oledWakeBtn'),
    publishModal: document.getElementById('publishModal'),
    publishHandle: document.getElementById('publishHandle'),
    closePublishBtn: document.getElementById('closePublishBtn'),
    publishTitleInput: document.getElementById('publishTitleInput'),
    publishTitleCount: document.getElementById('publishTitleCount'),
    publishDescInput: document.getElementById('publishDescInput'),
    publishDescCount: document.getElementById('publishDescCount'),
    publishProjectChips: document.getElementById('publishProjectChips'),
    publishProjectInput: document.getElementById('publishProjectInput'),
    projectStatusBadge: document.getElementById('projectStatusBadge'),
    visPublicBtn: document.getElementById('visPublicBtn'),
    visUnlistedBtn: document.getElementById('visUnlistedBtn'),
    publishFeedback: document.getElementById('publishFeedback'),
    submitPublishBtn: document.getElementById('submitPublishBtn'),
    openWebPublishLink: document.getElementById('openWebPublishLink'),
    copyPublishedBtn: document.getElementById('copyPublishedBtn'),
    hackatimeModal: document.getElementById('hackatimeModal'),
    hackatimeTodayLabel: document.getElementById('hackatimeTodayLabel'),
    closeHackatimeBtn: document.getElementById('closeHackatimeBtn'),
    hackatimeKeyInput: document.getElementById('hackatimeKeyInput'),
    hackatimeProjectInput: document.getElementById('hackatimeProjectInput'),
    hackatimeQueueStatus: document.getElementById('hackatimeQueueStatus'),
    saveHackatimeBtn: document.getElementById('saveHackatimeBtn'),
    flushHackatimeBtn: document.getElementById('flushHackatimeBtn'),
    disconnectHackatimeBtn: document.getElementById('disconnectHackatimeBtn'),
    legalModal: document.getElementById('legalModal'),
    closeLegalBtn: document.getElementById('closeLegalBtn')
  };

  const clockOffset = new ClockOffset();
  const ratchet = new SessionTimerRatchet();
  const api = new LookoutApiClient(clockOffset);
  const hackatime = new HackatimeClient();

  const state = {
    source: 'camera', facingMode: 'environment', localIntervalSec: 5,
    stream: null, wakeLock: null, wakeLockPending: false,
    isRecording: false, isPaused: false, isExporting: false,
    token: '', clipsEnabled: false, frameIntervalMs: DEFAULT_CLIP_INTERVAL_MS,
    panelUrl: '', panelToken: '', frames: [], clipBuffer: [],
    seedUploaded: false, uploadedUnits: 0, uploadedClips: 0,
    captureTimer: null, uiTicker: null, hackatimeTicker: null,
    uploadQueue: Promise.resolve(),
    publishState: { projects: [], visibility: 'UNLISTED', isSubmitting: false, publishedUrl: '' }
  };

  const canvas = document.createElement('canvas');
  const ctx = canvas.getContext('2d', { willReadFrequently: false });

  function setStatus(msg) { els.statusBanner.textContent = msg; }

  function updateHud() {
    const formatted = SessionTimerRatchet.formatDuration(ratchet.getDisplaySeconds());
    els.elapsedLabel.textContent = formatted;
    els.oledTimer.textContent = formatted;
    els.frameCountLabel.textContent = `${state.frames.length} frames`;
    els.clipBadge.textContent = state.token
      ? (state.clipsEnabled ? `${state.uploadedClips} clips · ${state.uploadedUnits} synced` : `${state.uploadedUnits} synced`)
      : 'Local';
    els.recDot.className = 'rec-dot' + (state.isRecording ? (state.isPaused ? ' paused' : ' live') : '');
    els.exportBtn.disabled = state.isExporting || state.frames.length === 0;
    els.publishLapseBtn.disabled = !state.panelUrl && !state.panelToken;
  }

  async function acquireWakeLock() {
    if (!('wakeLock' in navigator) || state.wakeLock || state.wakeLockPending) return;
    state.wakeLockPending = true;
    try {
      const sentinel = await navigator.wakeLock.request('screen');
      state.wakeLock = sentinel;
      els.wakeLockStatus.textContent = 'Wake lock active';
      sentinel.addEventListener('release', () => {
        state.wakeLock = null;
        els.wakeLockStatus.textContent = 'Wake lock released';
      });
    } catch (_) {
      els.wakeLockStatus.textContent = 'Wake lock unavailable';
    } finally {
      state.wakeLockPending = false;
    }
  }

  async function releaseWakeLock() {
    if (!state.wakeLock) return;
    try { await state.wakeLock.release(); } catch (_) {}
    state.wakeLock = null;
    els.wakeLockStatus.textContent = 'Wake lock idle';
  }

  function stopStream() {
    if (state.stream) { state.stream.getTracks().forEach((t) => t.stop()); state.stream = null; }
    els.previewVideo.srcObject = null;
    els.stagePlaceholder.classList.remove('hidden');
  }

  async function startStream() {
    stopStream();
    if (state.source === 'screen') {
      if (!navigator.mediaDevices || !navigator.mediaDevices.getDisplayMedia) {
        throw new Error('Screen capture is not supported in this mobile browser. Use Camera mode or Lookout Android.');
      }
      state.stream = await navigator.mediaDevices.getDisplayMedia({ video: { frameRate: { ideal: 10, max: 15 } }, audio: false });
    } else {
      state.stream = await navigator.mediaDevices.getUserMedia({
        video: { facingMode: state.facingMode, width: { ideal: 1280 }, height: { ideal: 720 } }, audio: false
      });
    }
    els.previewVideo.srcObject = state.stream;
    await els.previewVideo.play();
    els.stagePlaceholder.classList.add('hidden');
    state.stream.getVideoTracks()[0]?.addEventListener('ended', () => { if (state.isRecording) stopRecording(); });
  }

  function captureFrameAsync() {
    return new Promise((resolve) => {
      const vw = els.previewVideo.videoWidth;
      const vh = els.previewVideo.videoHeight;
      if (!vw || !vh) return resolve(null);
      const scale = Math.min(1, MAX_DIMENSION / Math.max(vw, vh));
      const w = Math.max(2, Math.round((vw * scale) / 2) * 2);
      const h = Math.max(2, Math.round((vh * scale) / 2) * 2);
      canvas.width = w;
      canvas.height = h;
      ctx.drawImage(els.previewVideo, 0, 0, w, h);
      const capturedAtIso = state.token ? clockOffset.serverNowIso() : new Date().toISOString();
      canvas.toBlob((blob) => resolve(blob ? { blob, width: w, height: h, capturedAtIso } : null), 'image/jpeg', 0.82);
    });
  }

  function pickClipMime() {
    if (typeof MediaRecorder === 'undefined') return '';
    return ['video/mp4;codecs=avc1.42E01E', 'video/mp4;codecs=avc1', 'video/mp4'].find((m) => MediaRecorder.isTypeSupported(m)) || '';
  }

  async function encodeFramesToMp4Clip(frames) {
    const mime = pickClipMime();
    if (!mime || !frames.length) return null;
    const off = document.createElement('canvas');
    off.width = frames[0].width; off.height = frames[0].height;
    const octx = off.getContext('2d');
    const stream = off.captureStream(6);
    const chunks = [];
    const rec = new MediaRecorder(stream, { mimeType: mime, videoBitsPerSecond: 320_000 });
    const done = new Promise((resolve, reject) => {
      rec.ondataavailable = (e) => { if (e.data && e.data.size > 0) chunks.push(e.data); };
      rec.onerror = (e) => reject(e.error || new Error('Clip encoder error'));
      rec.onstop = () => resolve(new Blob(chunks, { type: 'video/mp4' }));
    });
    rec.start();
    for (const f of frames) {
      const bmp = await createImageBitmap(f.blob);
      octx.drawImage(bmp, 0, 0, off.width, off.height);
      bmp.close();
      await new Promise((r) => setTimeout(r, 170));
    }
    rec.stop();
    const blob = await done;
    return { blob, mime: 'video/mp4', width: off.width, height: off.height, frameCount: frames.length, capturedAtIso: frames[frames.length - 1].capturedAtIso };
  }

  function enqueueUpload(task) {
    state.uploadQueue = state.uploadQueue.then(task).catch((err) => {
      if (err instanceof SessionConflictError) { setStatus('Session ended on server (409). Stopping.'); stopRecording(true); }
      else setStatus(`Upload warning: ${err.message}`);
    });
    return state.uploadQueue;
  }

  async function verifySessionToken(rawInput) {
    const tok = extractToken(rawInput);
    if (!tok) {
      state.token = ''; state.clipsEnabled = false; state.panelUrl = ''; state.panelToken = '';
      els.cloudStatus.textContent = 'Local Studio (unbounded)';
      els.modeBadge.textContent = 'Local Studio'; els.modeBadge.className = 'badge-pill badge-local';
      els.cadenceHint.textContent = 'Local cadence';
      updateHud();
      return null;
    }
    state.token = tok;
    els.cloudStatus.textContent = 'Verifying session...';
    try {
      const info = await api.getSession(tok);
      state.clipsEnabled = Boolean(info.clips !== false);
      state.frameIntervalMs = Math.max(500, Math.min(30_000, Number(info.frameIntervalMs) || DEFAULT_CLIP_INTERVAL_MS));
      state.panelUrl = info.panelUrl || info.redirectUrl || '';
      state.panelToken = extractPanelToken(state.panelUrl);
      if (Number.isFinite(info.trackedSeconds)) ratchet.onServerTrackedSeconds(info.trackedSeconds);
      els.cloudStatus.textContent = state.clipsEnabled ? 'Cloud · Clips (6 fpm)' : 'Cloud · JPEG';
      els.modeBadge.textContent = state.clipsEnabled ? 'Clips 6fpm' : 'Cloud JPEG';
      els.modeBadge.className = 'badge-pill badge-clips';
      els.cadenceHint.textContent = state.clipsEnabled ? `Server cadence (${Math.round(state.frameIntervalMs / 1000)}s)` : 'Server cadence';
      setStatus(`Connected to Lookout session (${state.clipsEnabled ? 'Clips Mode 6 fpm' : 'JPEG Mode'}).`);
      updateHud();
      return info;
    } catch (err) {
      els.cloudStatus.textContent = `Token error: ${err.message}`;
      setStatus(`Could not verify Lookout token: ${err.message}`);
      return null;
    }
  }

  function scheduleNextCapture(delayMs) {
    clearTimeout(state.captureTimer);
    if (!state.isRecording || state.isPaused) return;
    state.captureTimer = setTimeout(runCaptureTick, delayMs);
  }

  async function runCaptureTick() {
    if (!state.isRecording || state.isPaused) return;
    const frame = await captureFrameAsync();
    if (!frame) return scheduleNextCapture(1000);
    state.frames.push(frame);
    if (state.frames.length > MAX_LOCAL_FRAMES_RAM) state.frames.shift();

    if (!state.token) {
      ratchet.commitLocalProgress(); updateHud();
      return scheduleNextCapture(state.localIntervalSec * 1000);
    }
    if (!state.seedUploaded) {
      state.seedUploaded = true;
      enqueueUpload(async () => {
        const res = await api.uploadFrameEndToEnd(state.token, frame, false);
        state.uploadedUnits += 1; ratchet.onServerTrackedSeconds(res.trackedSeconds); updateHud();
      });
      return scheduleNextCapture(state.clipsEnabled ? state.frameIntervalMs : 60_000);
    }
    if (state.clipsEnabled) {
      state.clipBuffer.push(frame);
      if (state.clipBuffer.length >= 6 || state.clipBuffer.length >= MAX_CLIP_FRAMES) {
        const batch = state.clipBuffer.splice(0, state.clipBuffer.length);
        enqueueUpload(async () => {
          const clip = await encodeFramesToMp4Clip(batch).catch(() => null);
          const { confirm, usedClip } = await api.uploadClipWithJpegFallback(state.token, clip, batch[batch.length - 1], false);
          state.uploadedUnits += 1; if (usedClip) state.uploadedClips += 1;
          ratchet.onServerTrackedSeconds(confirm.trackedSeconds); updateHud();
        });
      }
      updateHud();
      return scheduleNextCapture(state.frameIntervalMs);
    }
    enqueueUpload(async () => {
      const res = await api.uploadFrameEndToEnd(state.token, frame, false);
      state.uploadedUnits += 1; ratchet.onServerTrackedSeconds(res.trackedSeconds); updateHud();
    });
    updateHud();
    scheduleNextCapture(60_000);
  }

  async function startRecording() {
    try {
      setStatus('Starting capture stream...');
      state.frames = []; state.clipBuffer = []; state.uploadedUnits = 0; state.uploadedClips = 0; state.seedUploaded = false;
      ratchet.reset();
      const rawTok = els.tokenInput.value.trim();
      await verifySessionToken(rawTok);
      ratchet.configure(60, !state.token);
      await startStream();
      await acquireWakeLock();
      state.isRecording = true; state.isPaused = false;
      ratchet.startTicking();
      els.recordBtn.textContent = 'Stop Timelapse';
      els.pauseBtn.disabled = false; els.pauseBtn.textContent = 'Pause';
      setStatus(state.token ? 'Recording & syncing to Lookout cloud...' : 'Recording locally (unbounded offline timer).');
      clearInterval(state.uiTicker); state.uiTicker = setInterval(updateHud, 500);
      clearInterval(state.hackatimeTicker);
      state.hackatimeTicker = setInterval(() => {
        if (state.isRecording && !state.isPaused) { hackatime.enqueueHeartbeat(hackatime.cfg.project); hackatime.flushQueue().catch(() => {}); }
      }, 120_000);
      updateHud();
      scheduleNextCapture(350);
    } catch (err) { setStatus(`Failed to start: ${err.message}`); stopStream(); }
  }

  async function togglePause() {
    if (!state.isRecording) return;
    if (!state.isPaused) {
      state.isPaused = true; clearTimeout(state.captureTimer); state.clipBuffer = [];
      els.pauseBtn.textContent = 'Resume';
      if (state.token) {
        const finalFrame = await captureFrameAsync();
        if (finalFrame) await enqueueUpload(async () => { const res = await api.uploadFrameEndToEnd(state.token, finalFrame, true); ratchet.onServerTrackedSeconds(res.trackedSeconds); });
        try { const info = await api.pauseSession(state.token); ratchet.onSessionInactive(info.trackedSeconds); }
        catch (err) { ratchet.onSessionInactive(); setStatus(`Paused locally (server: ${err.message})`); }
      } else ratchet.onSessionInactive();
      setStatus('Paused.'); updateHud();
    } else {
      state.isPaused = false; state.seedUploaded = false; els.pauseBtn.textContent = 'Pause';
      if (state.token) { try { const info = await api.resumeSession(state.token); ratchet.onServerTrackedSeconds(info.trackedSeconds); } catch (err) { setStatus(`Resume warning: ${err.message}`); } }
      ratchet.startTicking(); setStatus('Resumed recording.'); updateHud(); scheduleNextCapture(250);
    }
  }

  async function stopRecording(fromConflict = false) {
    if (!state.isRecording) return;
    state.isRecording = false; state.isPaused = false;
    clearTimeout(state.captureTimer); clearInterval(state.uiTicker); clearInterval(state.hackatimeTicker);
    state.clipBuffer = [];
    els.recordBtn.textContent = 'Start Timelapse'; els.pauseBtn.disabled = true;
    if (state.token && !fromConflict) {
      setStatus('Flushing final frame & stopping Lookout session...');
      const finalFrame = await captureFrameAsync();
      if (finalFrame) await enqueueUpload(async () => { const res = await api.uploadFrameEndToEnd(state.token, finalFrame, true); ratchet.onServerTrackedSeconds(res.trackedSeconds); });
      try {
        const info = await api.stopSession(state.token);
        if (info.panelUrl || info.redirectUrl) { state.panelUrl = info.panelUrl || info.redirectUrl; state.panelToken = extractPanelToken(state.panelUrl); }
        ratchet.onSessionInactive(info.trackedSeconds);
        setStatus('Session stopped cleanly. Ready to export or publish to Lapse.');
      } catch (err) { ratchet.onSessionInactive(); setStatus(`Stopped locally (server note: ${err.message}).`); }
    } else {
      ratchet.onSessionInactive();
      if (!fromConflict) setStatus(`Stopped. ${state.frames.length} frames ready to export.`);
    }
    stopStream(); await releaseWakeLock(); updateHud();
  }

  async function exportTimelapse() {
    if (state.isExporting || state.frames.length === 0) return;
    state.isExporting = true; els.exportBtn.textContent = 'Exporting...'; updateHud();
    try {
      const mime = ['video/mp4;codecs=avc1.42E01E', 'video/mp4', 'video/webm;codecs=vp9', 'video/webm;codecs=vp8', 'video/webm']
        .find((m) => typeof MediaRecorder !== 'undefined' && MediaRecorder.isTypeSupported(m));
      if (!mime) throw new Error('MediaRecorder video export is not supported in this browser.');
      const ext = mime.startsWith('video/mp4') ? 'mp4' : 'webm';
      const off = document.createElement('canvas'); off.width = state.frames[0].width; off.height = state.frames[0].height;
      const octx = off.getContext('2d'); const stream = off.captureStream(EXPORT_FPS); const track = stream.getVideoTracks()[0];
      const chunks = []; const rec = new MediaRecorder(stream, { mimeType: mime, videoBitsPerSecond: 2_400_000 });
      const stopped = new Promise((resolve, reject) => {
        rec.ondataavailable = (e) => { if (e.data && e.data.size > 0) chunks.push(e.data); };
        rec.onerror = (e) => reject(e.error || new Error('Encoder error'));
        rec.onstop = () => resolve(new Blob(chunks, { type: mime }));
      });
      rec.start();
      for (const f of state.frames) {
        const bmp = await createImageBitmap(f.blob); octx.drawImage(bmp, 0, 0, off.width, off.height); bmp.close();
        if (track && typeof track.requestFrame === 'function') track.requestFrame();
        await new Promise((r) => requestAnimationFrame(r));
      }
      rec.stop();
      const blob = await stopped; const url = URL.createObjectURL(blob);
      const a = document.createElement('a'); a.href = url; a.download = `lookout-timelapse-${Date.now()}.${ext}`; a.click();
      setTimeout(() => URL.revokeObjectURL(url), 10_000);
      setStatus(`Exported ${state.frames.length}-frame ${ext.toUpperCase()} (${(blob.size / (1024 * 1024)).toFixed(2)} MB).`);
    } catch (err) { setStatus(`Export failed: ${err.message}`); }
    finally { state.isExporting = false; els.exportBtn.textContent = 'Export Video'; updateHud(); }
  }

  function updateProjectBadge() {
    const val = els.publishProjectInput.value.trim();
    if (!val) { els.projectStatusBadge.className = 'project-badge neutral'; els.projectStatusBadge.textContent = 'No Hackatime project selected (optional).'; return; }
    const existing = state.publishState.projects.find((p) => p.toLowerCase() === val.toLowerCase());
    if (existing) { els.projectStatusBadge.className = 'project-badge existing'; els.projectStatusBadge.textContent = `Adding to EXISTING Hackatime project: "${existing}"`; }
    else { els.projectStatusBadge.className = 'project-badge new'; els.projectStatusBadge.textContent = `Will create a NEW Hackatime project: "${val}"`; }
  }

  function renderProjectChips() {
    els.publishProjectChips.innerHTML = '';
    const current = els.publishProjectInput.value.trim().toLowerCase();
    state.publishState.projects.forEach((name) => {
      const btn = document.createElement('button'); btn.type = 'button';
      btn.className = 'chip' + (name.toLowerCase() === current ? ' active' : ''); btn.textContent = name;
      btn.addEventListener('click', () => { els.publishProjectInput.value = name; renderProjectChips(); updateProjectBadge(); });
      els.publishProjectChips.appendChild(btn);
    });
  }

  async function openPublishModal() {
    els.publishModal.classList.remove('hidden'); els.publishFeedback.classList.add('hidden'); els.copyPublishedBtn.classList.add('hidden');
    els.openWebPublishLink.href = state.panelUrl || 'https://lapse.hackclub.com/';
    if (hackatime.cfg.project && !els.publishProjectInput.value) els.publishProjectInput.value = hackatime.cfg.project;
    updateProjectBadge();
    if (!state.panelToken) {
      els.publishFeedback.textContent = 'No panel token found for direct API publish — use "Open Web Publish Page Instead".';
      els.publishFeedback.classList.remove('hidden'); return;
    }
    try {
      const [panelResp, projResp] = await Promise.all([
        fetch(`${LAPSE_API_BASE}/lookout/panel/${encodeURIComponent(state.panelToken)}`),
        fetch(`${LAPSE_API_BASE}/lookout/panel/${encodeURIComponent(state.panelToken)}/hackatime-projects`)
      ]);
      if (panelResp.ok) { const info = await panelResp.json(); if (info.handle) els.publishHandle.textContent = `@${info.handle} · Hack Club Lapse`; }
      if (projResp.ok) {
        const pjson = await projResp.json();
        const names = Array.isArray(pjson) ? pjson : (pjson.projects || []);
        state.publishState.projects = names.map((x) => (typeof x === 'string' ? x : x.name)).filter(Boolean);
        renderProjectChips(); updateProjectBadge();
      }
    } catch (_) {
      els.publishFeedback.textContent = 'Browser CORS blocked direct Lapse API fetch. Use "Open Web Publish Page Instead".';
      els.publishFeedback.classList.remove('hidden');
    }
  }

  async function submitPublish() {
    if (state.publishState.isSubmitting || !state.panelToken) return;
    const name = els.publishTitleInput.value.trim(); if (name.length < 2) return;
    state.publishState.isSubmitting = true; els.submitPublishBtn.disabled = true; els.closePublishBtn.disabled = true; els.submitPublishBtn.textContent = 'Publishing...';
    try {
      const resp = await fetch(`${LAPSE_API_BASE}/lookout/panel/${encodeURIComponent(state.panelToken)}`, {
        method: 'POST', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ name, description: els.publishDescInput.value.trim(), visibility: state.publishState.visibility, hackatimeProject: els.publishProjectInput.value.trim() || null })
      });
      const json = await resp.json().catch(() => ({}));
      if (!resp.ok) throw new Error(json.error || `HTTP ${resp.status}`);
      state.publishState.publishedUrl = json.url || json.timelapseUrl || state.panelUrl;
      els.publishFeedback.textContent = `Published to Lapse! ${state.publishState.publishedUrl}`;
      els.publishFeedback.classList.remove('hidden'); els.copyPublishedBtn.classList.remove('hidden');
    } catch (err) {
      els.publishFeedback.textContent = `Publish failed: ${err.message}. Try "Open Web Publish Page Instead".`;
      els.publishFeedback.classList.remove('hidden');
    } finally {
      state.publishState.isSubmitting = false; els.submitPublishBtn.disabled = els.publishTitleInput.value.trim().length < 2;
      els.closePublishBtn.disabled = false; els.submitPublishBtn.textContent = 'Publish Timelapse';
    }
  }

  async function refreshHackatimeUi() {
    els.hackatimeKeyInput.value = hackatime.cfg.apiKey || '';
    els.hackatimeProjectInput.value = hackatime.cfg.project || '';
    els.hackatimeQueueStatus.textContent = `Offline queue: ${hackatime.cfg.queue.length} pending heartbeats.`;
    if (hackatime.cfg.apiKey) {
      els.hackatimeBtn.classList.add('connected');
      try { const today = await hackatime.fetchTodayStats(); els.hackatimeTodayLabel.textContent = `Today: ${today}`; els.hackatimeBtn.textContent = `Hackatime · ${today}`; }
      catch (_) { els.hackatimeTodayLabel.textContent = 'Connected (stats offline/CORS)'; els.hackatimeBtn.textContent = 'Hackatime · On'; }
    } else {
      els.hackatimeBtn.classList.remove('connected'); els.hackatimeBtn.textContent = 'Hackatime'; els.hackatimeTodayLabel.textContent = 'Not connected';
    }
  }

  els.srcCameraBtn.addEventListener('click', () => { state.source = 'camera'; els.srcCameraBtn.classList.add('active'); els.srcCameraBtn.setAttribute('aria-selected', 'true'); els.srcScreenBtn.classList.remove('active'); els.srcScreenBtn.setAttribute('aria-selected', 'false'); els.flipCameraBtn.disabled = false; els.sourceHint.textContent = `${state.facingMode === 'environment' ? 'Rear' : 'Front'} lens · 1280px max`; });
  els.srcScreenBtn.addEventListener('click', () => { state.source = 'screen'; els.srcScreenBtn.classList.add('active'); els.srcScreenBtn.setAttribute('aria-selected', 'true'); els.srcCameraBtn.classList.remove('active'); els.srcCameraBtn.setAttribute('aria-selected', 'false'); els.flipCameraBtn.disabled = true; els.sourceHint.textContent = 'Desktop/browser display capture'; });
  els.flipCameraBtn.addEventListener('click', () => { state.facingMode = state.facingMode === 'environment' ? 'user' : 'environment'; els.sourceHint.textContent = `${state.facingMode === 'environment' ? 'Rear' : 'Front'} lens · 1280px max`; });
  els.speedGroup.querySelectorAll('button[data-interval]').forEach((btn) => {
    btn.addEventListener('click', () => {
      state.localIntervalSec = Number(btn.dataset.interval) || 5;
      els.speedGroup.querySelectorAll('button').forEach((b) => { const active = b === btn; b.classList.toggle('active', active); b.setAttribute('aria-checked', String(active)); });
    });
  });
  els.toggleTokenBtn.addEventListener('click', () => { const isPw = els.tokenInput.type === 'password'; els.tokenInput.type = isPw ? 'text' : 'password'; els.toggleTokenBtn.textContent = isPw ? 'Hide' : 'Show'; });
  els.verifyTokenBtn.addEventListener('click', () => verifySessionToken(els.tokenInput.value));
  els.recordBtn.addEventListener('click', () => (state.isRecording ? stopRecording() : startRecording()));
  els.pauseBtn.addEventListener('click', togglePause);
  els.exportBtn.addEventListener('click', exportTimelapse);
  els.publishLapseBtn.addEventListener('click', openPublishModal);
  els.clearFramesBtn.addEventListener('click', () => { if (state.isRecording) return; state.frames = []; ratchet.reset(); updateHud(); setStatus('Cleared local frames.'); });
  els.oledDimBtn.addEventListener('click', () => { els.oledOverlay.classList.remove('hidden'); acquireWakeLock(); els.oledWakeBtn.focus(); });
  els.oledWakeBtn.addEventListener('click', () => els.oledOverlay.classList.add('hidden'));
  els.aboutBtn.addEventListener('click', () => els.legalModal.classList.remove('hidden'));
  els.closeLegalBtn.addEventListener('click', () => els.legalModal.classList.add('hidden'));
  els.hackatimeBtn.addEventListener('click', () => { els.hackatimeModal.classList.remove('hidden'); refreshHackatimeUi(); });
  els.closeHackatimeBtn.addEventListener('click', () => els.hackatimeModal.classList.add('hidden'));
  els.saveHackatimeBtn.addEventListener('click', async () => { hackatime.cfg.apiKey = HackatimeClient.extractApiKeyFromPaste(els.hackatimeKeyInput.value); hackatime.cfg.project = els.hackatimeProjectInput.value.trim(); hackatime.cfg.enabled = Boolean(hackatime.cfg.apiKey); hackatime.save(); await refreshHackatimeUi(); });
  els.flushHackatimeBtn.addEventListener('click', async () => { try { const r = await hackatime.flushQueue(); els.hackatimeQueueStatus.textContent = `Flushed ${r.flushed} heartbeats (${r.remaining} remaining).`; } catch (err) { els.hackatimeQueueStatus.textContent = `Flush note: ${err.message}`; } });
  els.disconnectHackatimeBtn.addEventListener('click', () => { hackatime.cfg = { apiKey: '', project: '', enabled: false, queue: [] }; hackatime.save(); refreshHackatimeUi(); });
  els.closePublishBtn.addEventListener('click', () => { if (!state.publishState.isSubmitting) els.publishModal.classList.add('hidden'); });
  els.publishTitleInput.addEventListener('input', () => { els.publishTitleCount.textContent = `${els.publishTitleInput.value.length}/60`; els.submitPublishBtn.disabled = state.publishState.isSubmitting || els.publishTitleInput.value.trim().length < 2; });
  els.publishDescInput.addEventListener('input', () => { els.publishDescCount.textContent = `${els.publishDescInput.value.length}/280`; });
  els.publishProjectInput.addEventListener('input', () => { renderProjectChips(); updateProjectBadge(); });
  els.visPublicBtn.addEventListener('click', () => { state.publishState.visibility = 'PUBLIC'; els.visPublicBtn.classList.add('active'); els.visPublicBtn.setAttribute('aria-checked', 'true'); els.visUnlistedBtn.classList.remove('active'); els.visUnlistedBtn.setAttribute('aria-checked', 'false'); });
  els.visUnlistedBtn.addEventListener('click', () => { state.publishState.visibility = 'UNLISTED'; els.visUnlistedBtn.classList.add('active'); els.visUnlistedBtn.setAttribute('aria-checked', 'true'); els.visPublicBtn.classList.remove('active'); els.visPublicBtn.setAttribute('aria-checked', 'false'); });
  els.submitPublishBtn.addEventListener('click', submitPublish);
  els.copyPublishedBtn.addEventListener('click', () => { if (state.publishState.publishedUrl) navigator.clipboard?.writeText(state.publishState.publishedUrl); });
  document.addEventListener('keydown', (e) => {
    if (e.key !== 'Escape') return;
    if (!els.oledOverlay.classList.contains('hidden')) els.oledOverlay.classList.add('hidden');
    else if (!els.legalModal.classList.contains('hidden')) els.legalModal.classList.add('hidden');
    else if (!els.hackatimeModal.classList.contains('hidden')) els.hackatimeModal.classList.add('hidden');
    else if (!els.publishModal.classList.contains('hidden') && !state.publishState.isSubmitting) els.publishModal.classList.add('hidden');
  });
  document.addEventListener('visibilitychange', () => { if (document.visibilityState === 'visible' && (state.isRecording || !els.oledOverlay.classList.contains('hidden'))) acquireWakeLock(); });

  const urlParams = new URLSearchParams(window.location.search);
  if (urlParams.get('mode') === 'screen') els.srcScreenBtn.click();
  const initialToken = extractToken(window.location.search);
  if (initialToken) { els.tokenInput.value = initialToken; verifySessionToken(initialToken); }
  refreshHackatimeUi();
  updateHud();
  if ('serviceWorker' in navigator) navigator.serviceWorker.register('./sw.js').catch(() => {});
})();
