(() => {
  'use strict';

  const LOOKOUT_API_BASE = 'https://lookout.hackclub.com/api/sessions';
  const MAX_DIMENSION = 1280;
  const EXPORT_FPS = 30;
  const INSTALL_DISMISSED_KEY = 'lookout_ios_install_dismissed';

  const els = {
    iosInstallBanner: document.getElementById('iosInstallBanner'),
    dismissInstallBtn: document.getElementById('dismissInstallBtn'),
    oledToggleBtn: document.getElementById('oledToggleBtn'),
    legalBtn: document.getElementById('legalBtn'),
    previewVideo: document.getElementById('previewVideo'),
    stageEmpty: document.getElementById('stageEmpty'),
    recDot: document.getElementById('recDot'),
    elapsedLabel: document.getElementById('elapsedLabel'),
    frameCountLabel: document.getElementById('frameCountLabel'),
    wakeLockStatus: document.getElementById('wakeLockStatus'),
    modeCameraBtn: document.getElementById('modeCameraBtn'),
    modeScreenBtn: document.getElementById('modeScreenBtn'),
    flipCameraBtn: document.getElementById('flipCameraBtn'),
    cameraFacingLabel: document.getElementById('cameraFacingLabel'),
    speedGroup: document.getElementById('speedGroup'),
    tokenInput: document.getElementById('tokenInput'),
    cloudStatus: document.getElementById('cloudStatus'),
    recordBtn: document.getElementById('recordBtn'),
    pauseBtn: document.getElementById('pauseBtn'),
    exportBtn: document.getElementById('exportBtn'),
    exportProgressWrap: document.getElementById('exportProgressWrap'),
    exportProgressFill: document.getElementById('exportProgressFill'),
    statusMessage: document.getElementById('statusMessage'),
    exportMeta: document.getElementById('exportMeta'),
    clearSessionBtn: document.getElementById('clearSessionBtn'),
    oledOverlay: document.getElementById('oledOverlay'),
    oledTimer: document.getElementById('oledTimer'),
    oledFrames: document.getElementById('oledFrames'),
    legalModal: document.getElementById('legalModal'),
    closeLegalBtn: document.getElementById('closeLegalBtn')
  };

  const state = {
    mode: 'camera', // 'camera' | 'screen'
    facingMode: 'environment', // 'environment' | 'user'
    intervalSec: 10,
    stream: null,
    wakeLock: null,
    isRecording: false,
    isPaused: false,
    isExporting: false,
    elapsedMs: 0,
    lastTickAt: 0,
    timerId: null,
    captureTimeoutId: null,
    frames: [], // Array<{ blob: Blob, width: number, height: number, capturedAt: number }>
    uploadedCount: 0,
    uploadQueue: Promise.resolve(),
    cloudStopped: false
  };

  const captureCanvas = document.createElement('canvas');
  const captureCtx = captureCanvas.getContext('2d', { alpha: false });

  function registerServiceWorker() {
    if ('serviceWorker' in navigator) {
      window.addEventListener('load', () => {
        navigator.serviceWorker.register('./sw.js').catch(() => {});
      });
    }
  }

  function initPlatformFeatures() {
    if (navigator.mediaDevices && typeof navigator.mediaDevices.getDisplayMedia === 'function') {
      els.modeScreenBtn.classList.remove('hidden');
    }

    const ua = navigator.userAgent || '';
    const isIOS = /iPhone|iPad|iPod/i.test(ua) || (navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1);
    const isSafari = /Safari/i.test(ua) && !/CriOS|FxiOS|EdgiOS/i.test(ua);
    const isStandalone = window.matchMedia('(display-mode: standalone)').matches || window.navigator.standalone === true;
    const dismissed = localStorage.getItem(INSTALL_DISMISSED_KEY) === '1';

    if (isIOS && isSafari && !isStandalone && !dismissed) {
      els.iosInstallBanner.classList.remove('hidden');
    }

    const urlToken = extractToken(window.location.href);
    if (urlToken) {
      els.tokenInput.value = urlToken;
      updateCloudStatusLabel();
    }
  }

  function extractToken(raw) {
    const trimmed = (raw || '').trim();
    if (!trimmed) return '';
    try {
      const parsed = new URL(trimmed);
      const param = parsed.searchParams.get('token');
      if (param) return param.trim();
      const match = parsed.pathname.match(/\/sessions\/([^/]+)/);
      if (match && match[1]) return decodeURIComponent(match[1]);
    } catch {
      // Raw token string
    }
    return trimmed;
  }

  function formatDuration(ms) {
    const totalSec = Math.floor(ms / 1000);
    const hrs = Math.floor(totalSec / 3600);
    const mins = Math.floor((totalSec % 3600) / 60);
    const secs = totalSec % 60;
    return [hrs, mins, secs].map((n) => String(n).padStart(2, '0')).join(':');
  }

  function setStatus(msg) {
    els.statusMessage.textContent = msg;
  }

  function updateHud() {
    const formatted = formatDuration(state.elapsedMs);
    const countText = `${state.frames.length} ${state.frames.length === 1 ? 'frame' : 'frames'}`;
    els.elapsedLabel.textContent = formatted;
    els.frameCountLabel.textContent = countText;
    els.oledTimer.textContent = formatted;
    els.oledFrames.textContent = countText;

    els.recDot.classList.remove('live', 'paused');
    if (state.isRecording && !state.isPaused) {
      els.recDot.classList.add('live');
    } else if (state.isRecording && state.isPaused) {
      els.recDot.classList.add('paused');
    }

    const hasFrames = state.frames.length > 0;
    els.exportBtn.disabled = !hasFrames || state.isRecording || state.isExporting;
    els.clearSessionBtn.classList.toggle('hidden', !hasFrames || state.isRecording);
    els.exportMeta.textContent = hasFrames
      ? `${(state.frames.length / EXPORT_FPS).toFixed(1)}s @ ${EXPORT_FPS}fps`
      : '';
  }

  function updateCloudStatusLabel(customText) {
    if (customText) {
      els.cloudStatus.textContent = customText;
      return;
    }
    const token = extractToken(els.tokenInput.value);
    if (!token) {
      els.cloudStatus.textContent = 'Offline only';
    } else if (state.uploadedCount > 0) {
      els.cloudStatus.textContent = `Synced ${state.uploadedCount}`;
    } else {
      els.cloudStatus.textContent = 'Cloud ready';
    }
  }

  async function acquireWakeLock() {
    if (!('wakeLock' in navigator)) {
      els.wakeLockStatus.textContent = 'Wake lock unavailable';
      return;
    }
    try {
      state.wakeLock = await navigator.wakeLock.request('screen');
      els.wakeLockStatus.textContent = 'Wake lock active';
      state.wakeLock.addEventListener('release', () => {
        els.wakeLockStatus.textContent = 'Wake lock idle';
      });
    } catch {
      els.wakeLockStatus.textContent = 'Wake lock blocked';
    }
  }

  async function releaseWakeLock() {
    if (state.wakeLock) {
      try {
        await state.wakeLock.release();
      } catch {
        // Ignore release errors
      }
      state.wakeLock = null;
    }
    els.wakeLockStatus.textContent = 'Wake lock idle';
  }

  function stopStream() {
    if (state.stream) {
      state.stream.getTracks().forEach((track) => track.stop());
      state.stream = null;
    }
    els.previewVideo.srcObject = null;
    els.stageEmpty.classList.remove('hidden');
  }

  async function startStream() {
    stopStream();
    try {
      if (state.mode === 'screen') {
        state.stream = await navigator.mediaDevices.getDisplayMedia({
          video: { frameRate: { ideal: 15, max: 30 } },
          audio: false
        });
      } else {
        state.stream = await navigator.mediaDevices.getUserMedia({
          video: {
            facingMode: { ideal: state.facingMode },
            width: { ideal: 1920 },
            height: { ideal: 1080 }
          },
          audio: false
        });
      }

      const [videoTrack] = state.stream.getVideoTracks();
      if (videoTrack) {
        videoTrack.addEventListener('ended', () => {
          if (state.isRecording) {
            stopRecording();
          } else {
            stopStream();
          }
        });
      }

      els.previewVideo.setAttribute('playsinline', '');
      els.previewVideo.muted = true;
      els.previewVideo.autoplay = true;
      els.previewVideo.srcObject = state.stream;
      await els.previewVideo.play();
      els.stageEmpty.classList.add('hidden');
      return true;
    } catch (err) {
      setStatus(err && err.name === 'NotAllowedError'
        ? 'Permission denied by browser.'
        : 'Unable to start capture source.');
      return false;
    }
  }

  async function uploadFrameToLookout(blob, capturedAt, isFinal) {
    const token = extractToken(els.tokenInput.value);
    if (!token || state.cloudStopped) return;

    const encodedToken = encodeURIComponent(token);
    try {
      const urlRes = await fetch(
        `${LOOKOUT_API_BASE}/${encodedToken}/upload-url?capturedAt=${capturedAt}`,
        { method: 'GET', mode: 'cors' }
      );
      if (urlRes.status === 409) {
        state.cloudStopped = true;
        updateCloudStatusLabel('Session ended (409)');
        return;
      }
      if (!urlRes.ok) {
        throw new Error(`upload-url HTTP ${urlRes.status}`);
      }
      const meta = await urlRes.json();
      const uploadUrl = meta.uploadUrl || meta.url;
      const key = meta.key || meta.objectKey || meta.screenshotKey;
      if (!uploadUrl) {
        throw new Error('Missing uploadUrl in response');
      }

      const putRes = await fetch(uploadUrl, {
        method: 'PUT',
        headers: { 'Content-Type': 'image/jpeg' },
        body: blob
      });
      if (!putRes.ok) {
        throw new Error(`R2 PUT HTTP ${putRes.status}`);
      }

      const confirmRes = await fetch(`${LOOKOUT_API_BASE}/${encodedToken}/screenshots`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          key,
          capturedAt,
          final: Boolean(isFinal)
        })
      });
      if (confirmRes.status === 409) {
        state.cloudStopped = true;
        updateCloudStatusLabel('Session ended (409)');
        return;
      }
      if (!confirmRes.ok) {
        throw new Error(`screenshots HTTP ${confirmRes.status}`);
      }

      state.uploadedCount += 1;
      updateCloudStatusLabel(`Synced ${state.uploadedCount}`);
    } catch (err) {
      updateCloudStatusLabel('Cloud sync retry/err');
      console.warn('Lookout cloud upload failed:', err);
    }
  }

  function captureFrame(isFinal = false) {
    const video = els.previewVideo;
    const vw = video.videoWidth;
    const vh = video.videoHeight;
    if (!vw || !vh) return;

    const scale = Math.min(1, MAX_DIMENSION / Math.max(vw, vh));
    const targetW = Math.max(2, Math.round((vw * scale) / 2) * 2);
    const targetH = Math.max(2, Math.round((vh * scale) / 2) * 2);

    captureCanvas.width = targetW;
    captureCanvas.height = targetH;
    captureCtx.drawImage(video, 0, 0, targetW, targetH);

    const capturedAt = Date.now();
    captureCanvas.toBlob(
      (blob) => {
        if (!blob) return;
        state.frames.push({ blob, width: targetW, height: targetH, capturedAt });
        updateHud();

        const token = extractToken(els.tokenInput.value);
        if (token && !state.cloudStopped) {
          state.uploadQueue = state.uploadQueue.then(() =>
            uploadFrameToLookout(blob, capturedAt, isFinal)
          );
        }
      },
      'image/jpeg',
      0.85
    );
  }

  function scheduleNextCapture() {
    clearTimeout(state.captureTimeoutId);
    if (!state.isRecording || state.isPaused) return;
    state.captureTimeoutId = setTimeout(() => {
      if (!state.isRecording || state.isPaused) return;
      captureFrame(false);
      scheduleNextCapture();
    }, state.intervalSec * 1000);
  }

  async function startRecording() {
    if (!state.stream) {
      const ok = await startStream();
      if (!ok) return;
    }

    state.isRecording = true;
    state.isPaused = false;
    state.cloudStopped = false;
    state.lastTickAt = performance.now();

    els.recordBtn.textContent = 'Stop Timelapse';
    els.pauseBtn.disabled = false;
    els.pauseBtn.textContent = 'Pause';
    els.modeCameraBtn.disabled = true;
    els.modeScreenBtn.disabled = true;

    await acquireWakeLock();
    setStatus(`Recording every ${state.intervalSec}s`);
    updateHud();

    captureFrame(false);
    scheduleNextCapture();

    clearInterval(state.timerId);
    state.timerId = setInterval(() => {
      if (!state.isPaused) {
        const now = performance.now();
        state.elapsedMs += now - state.lastTickAt;
        state.lastTickAt = now;
        updateHud();
      }
    }, 250);
  }

  function togglePause() {
    if (!state.isRecording) return;
    state.isPaused = !state.isPaused;
    if (state.isPaused) {
      clearTimeout(state.captureTimeoutId);
      els.pauseBtn.textContent = 'Resume';
      setStatus('Paused');
    } else {
      state.lastTickAt = performance.now();
      els.pauseBtn.textContent = 'Pause';
      setStatus(`Recording every ${state.intervalSec}s`);
      scheduleNextCapture();
    }
    updateHud();
  }

  async function stopRecording() {
    if (!state.isRecording) return;
    clearTimeout(state.captureTimeoutId);
    clearInterval(state.timerId);

    const token = extractToken(els.tokenInput.value);
    if (token && !state.cloudStopped && state.stream) {
      captureFrame(true);
    }

    state.isRecording = false;
    state.isPaused = false;
    els.recordBtn.textContent = 'Start Timelapse';
    els.pauseBtn.disabled = true;
    els.pauseBtn.textContent = 'Pause';
    els.modeCameraBtn.disabled = false;
    els.modeScreenBtn.disabled = false;

    await releaseWakeLock();
    stopStream();
    setStatus(state.frames.length > 0 ? 'Session ready to export' : 'Stopped');
    updateHud();
  }

  function selectRecorderMime() {
    if (typeof MediaRecorder === 'undefined') return null;
    const candidates = [
      { mime: 'video/mp4;codecs=avc1.42E01E', ext: 'mp4' },
      { mime: 'video/mp4', ext: 'mp4' },
      { mime: 'video/webm;codecs=vp9', ext: 'webm' },
      { mime: 'video/webm;codecs=vp8', ext: 'webm' },
      { mime: 'video/webm', ext: 'webm' }
    ];
    for (const candidate of candidates) {
      if (MediaRecorder.isTypeSupported(candidate.mime)) {
        return candidate;
      }
    }
    return { mime: '', ext: 'webm' };
  }

  async function exportTimelapse() {
    if (state.frames.length === 0 || state.isExporting) return;

    const chosen = selectRecorderMime();
    if (!chosen) {
      setStatus('MediaRecorder is not supported in this browser.');
      return;
    }

    state.isExporting = true;
    updateHud();
    els.exportProgressWrap.classList.remove('hidden');
    els.exportProgressFill.style.width = '0%';
    setStatus('Encoding timelapse...');

    try {
      const first = state.frames[0];
      const exportCanvas = document.createElement('canvas');
      exportCanvas.width = first.width;
      exportCanvas.height = first.height;
      const ctx = exportCanvas.getContext('2d', { alpha: false });

      const stream = exportCanvas.captureStream(EXPORT_FPS);
      const options = chosen.mime
        ? { mimeType: chosen.mime, videoBitsPerSecond: 5_000_000 }
        : { videoBitsPerSecond: 5_000_000 };
      const recorder = new MediaRecorder(stream, options);
      const chunks = [];

      recorder.ondataavailable = (ev) => {
        if (ev.data && ev.data.size > 0) chunks.push(ev.data);
      };

      const stoppedPromise = new Promise((resolve) => {
        recorder.onstop = resolve;
      });

      recorder.start();
      const frameDelayMs = Math.round(1000 / EXPORT_FPS);

      for (let i = 0; i < state.frames.length; i += 1) {
        const bitmap = await createImageBitmap(state.frames[i].blob);
        ctx.fillStyle = '#000000';
        ctx.fillRect(0, 0, exportCanvas.width, exportCanvas.height);

        const scale = Math.min(
          exportCanvas.width / bitmap.width,
          exportCanvas.height / bitmap.height
        );
        const drawW = bitmap.width * scale;
        const drawH = bitmap.height * scale;
        const dx = (exportCanvas.width - drawW) / 2;
        const dy = (exportCanvas.height - drawH) / 2;
        ctx.drawImage(bitmap, dx, dy, drawW, drawH);
        bitmap.close();

        const pct = Math.round(((i + 1) / state.frames.length) * 100);
        els.exportProgressFill.style.width = `${pct}%`;
        await new Promise((r) => setTimeout(r, frameDelayMs));
      }

      recorder.stop();
      await stoppedPromise;
      stream.getTracks().forEach((t) => t.stop());

      const mimeType = chosen.mime || (chunks[0] && chunks[0].type) || 'video/webm';
      const outputBlob = new Blob(chunks, { type: mimeType });
      const filename = `lookout-timelapse-${new Date().toISOString().replace(/[:.]/g, '-')}.${chosen.ext}`;

      const file = new File([outputBlob], filename, { type: mimeType });
      if (navigator.canShare && navigator.canShare({ files: [file] })) {
        try {
          await navigator.share({ files: [file], title: 'Lookout Timelapse' });
          setStatus('Shared timelapse video.');
          return;
        } catch (shareErr) {
          if (shareErr && shareErr.name === 'AbortError') {
            setStatus('Share canceled.');
            return;
          }
        }
      }

      const url = URL.createObjectURL(outputBlob);
      const a = document.createElement('a');
      a.href = url;
      a.download = filename;
      document.body.appendChild(a);
      a.click();
      a.remove();
      setTimeout(() => URL.revokeObjectURL(url), 10_000);
      setStatus(`Exported ${filename}`);
    } catch (err) {
      console.error(err);
      setStatus('Export failed. Try fewer frames or a supported browser.');
    } finally {
      state.isExporting = false;
      els.exportProgressWrap.classList.add('hidden');
      updateHud();
    }
  }

  function setMode(nextMode) {
    if (state.isRecording || state.mode === nextMode) return;
    state.mode = nextMode;
    els.modeCameraBtn.classList.toggle('active', nextMode === 'camera');
    els.modeCameraBtn.setAttribute('aria-selected', String(nextMode === 'camera'));
    els.modeScreenBtn.classList.toggle('active', nextMode === 'screen');
    els.modeScreenBtn.setAttribute('aria-selected', String(nextMode === 'screen'));
    els.flipCameraBtn.classList.toggle('hidden', nextMode !== 'camera');
    stopStream();
    setStatus(nextMode === 'screen' ? 'Screen mode selected' : 'Camera mode selected');
  }

  async function flipCamera() {
    state.facingMode = state.facingMode === 'environment' ? 'user' : 'environment';
    els.cameraFacingLabel.textContent = state.facingMode === 'environment' ? 'Rear' : 'Front';
    if (state.stream && state.mode === 'camera') {
      await startStream();
    }
  }

  function clearSession() {
    if (state.isRecording) return;
    state.frames = [];
    state.elapsedMs = 0;
    state.uploadedCount = 0;
    state.cloudStopped = false;
    updateCloudStatusLabel();
    setStatus('Frames cleared');
    updateHud();
  }

  function openOledDim() {
    els.oledOverlay.classList.remove('hidden');
    if (!state.wakeLock) acquireWakeLock();
  }

  function closeOledDim() {
    els.oledOverlay.classList.add('hidden');
    if (!state.isRecording) releaseWakeLock();
  }

  function bindEvents() {
    els.dismissInstallBtn.addEventListener('click', () => {
      localStorage.setItem(INSTALL_DISMISSED_KEY, '1');
      els.iosInstallBanner.classList.add('hidden');
    });

    els.modeCameraBtn.addEventListener('click', () => setMode('camera'));
    els.modeScreenBtn.addEventListener('click', () => setMode('screen'));
    els.flipCameraBtn.addEventListener('click', flipCamera);

    els.speedGroup.addEventListener('click', (ev) => {
      const btn = ev.target.closest('[data-interval]');
      if (!btn) return;
      state.intervalSec = Number(btn.dataset.interval);
      els.speedGroup.querySelectorAll('[data-interval]').forEach((el) => {
        el.classList.toggle('active', el === btn);
      });
      if (state.isRecording && !state.isPaused) {
        setStatus(`Recording every ${state.intervalSec}s`);
        scheduleNextCapture();
      }
    });

    els.tokenInput.addEventListener('input', () => {
      state.cloudStopped = false;
      updateCloudStatusLabel();
    });

    els.recordBtn.addEventListener('click', () => {
      if (state.isRecording) {
        stopRecording();
      } else {
        startRecording();
      }
    });

    els.pauseBtn.addEventListener('click', togglePause);
    els.exportBtn.addEventListener('click', exportTimelapse);
    els.clearSessionBtn.addEventListener('click', clearSession);

    els.oledToggleBtn.addEventListener('click', openOledDim);
    els.oledOverlay.addEventListener('click', closeOledDim);

    els.legalBtn.addEventListener('click', () => els.legalModal.classList.remove('hidden'));
    els.closeLegalBtn.addEventListener('click', () => els.legalModal.classList.add('hidden'));
    els.legalModal.addEventListener('click', (ev) => {
      if (ev.target === els.legalModal) els.legalModal.classList.add('hidden');
    });

    document.addEventListener('keydown', (ev) => {
      if (ev.key === 'Escape') {
        els.legalModal.classList.add('hidden');
        closeOledDim();
      }
    });

    document.addEventListener('visibilitychange', () => {
      if (document.visibilityState === 'visible' && (state.isRecording || !els.oledOverlay.classList.contains('hidden'))) {
        acquireWakeLock();
      }
    });
  }

  registerServiceWorker();
  initPlatformFeatures();
  bindEvents();
  updateHud();
})();
