import http from 'node:http';
import os from 'node:os';
import crypto from 'node:crypto';

const PORT = 3000;

const ARABIC_ALPHABET = [
  'أ', 'ب', 'ت', 'ث', 'ج', 'ح', 'خ',
  'د', 'ذ', 'ر', 'ز', 'س', 'ش', 'ص',
  'ض', 'ط', 'ظ', 'ع', 'غ', 'ف', 'ق',
  'ك', 'ل', 'م', 'ن', 'هـ', 'و', 'ي',
];

const DEFAULT_CATEGORIES = ['ولد', 'بنت', 'جماد', 'حيوان', 'نبات', 'بلاد'];
const SUGGESTED_CATEGORIES = ['أكل', 'مهنة', 'فيلم', 'مشهور', 'ماركة', 'لون'];

function detectLocalIp() {
  const nets = os.networkInterfaces();
  for (const name of Object.keys(nets)) {
    for (const addr of nets[name] || []) {
      if (addr.family === 'IPv4' && !addr.internal) return addr.address;
    }
  }
  return '192.168.43.1';
}

const HOST_IP = detectLocalIp();

function normalizeArabic(input) {
  if (!input) return '';
  return String(input)
    .trim()
    .replace(/[\u064B-\u065F\u0670\u0640]/g, '')
    .replace(/[أإآٱ]/g, 'ا')
    .replace(/ة/g, 'ه')
    .replace(/ى/g, 'ي')
    .replace(/\s+/g, ' ')
    .toLowerCase();
}

function startsWithLetter(answer, wheelLetter) {
  const a = normalizeArabic(answer);
  const l = normalizeArabic(wheelLetter).charAt(0);
  return Boolean(a && l && a.charAt(0) === l);
}

function computeScores(players, categories, letter, answersByPlayer, rejectedSet) {
  const byCategory = {};
  const roundPointsByPlayer = {};
  for (const p of players) roundPointsByPlayer[p.id] = 0;

  for (const cat of categories) {
    const prelim = players.map((p) => {
      const raw = String((answersByPlayer[p.id] && answersByPlayer[p.id][cat]) || '').trim();
      const norm = normalizeArabic(raw);
      const isRejected = rejectedSet.has(`${cat}::${p.id}`);
      const validStart = norm.length > 0 && startsWithLetter(raw, letter);
      return { p, raw, norm, isRejected, validStart };
    });

    const freq = new Map();
    for (const item of prelim) {
      if (item.norm && item.validStart && !item.isRejected) {
        freq.set(item.norm, (freq.get(item.norm) || 0) + 1);
      }
    }

    byCategory[cat] = prelim.map((item) => {
      let status = 'EMPTY';
      let points = 0;
      if (!item.norm) {
        status = 'EMPTY';
        points = 0;
      } else if (!item.validStart) {
        status = 'WRONG_LETTER';
        points = 0;
      } else if (item.isRejected) {
        status = 'REJECTED';
        points = 0;
      } else if ((freq.get(item.norm) || 1) > 1) {
        status = 'DUPLICATE';
        points = 5;
      } else {
        status = 'UNIQUE';
        points = 10;
      }
      roundPointsByPlayer[item.p.id] = (roundPointsByPlayer[item.p.id] || 0) + points;
      return {
        playerId: item.p.id,
        playerName: item.p.name,
        category: cat,
        rawAnswer: item.raw,
        normalizedAnswer: item.norm,
        points,
        status,
        isRejected: item.isRejected,
      };
    });
  }

  return { byCategory, roundPointsByPlayer };
}

// ============================================================================
// REAL-TIME MULTIPLAYER ROOM ENGINE (SSE + HTTP POST)
// ============================================================================

const sseClients = new Map(); // clientId -> res
const clientToRoom = new Map(); // clientId -> roomCode
const rooms = new Map(); // roomCode -> internalRoom

function sendSse(clientId, payload) {
  const res = sseClients.get(clientId);
  if (!res || res.writableEnded) return;
  try {
    res.write(`data: ${JSON.stringify(payload)}\n\n`);
  } catch {
    sseClients.delete(clientId);
  }
}

function getDiscoveredRooms() {
  const list = [];
  for (const r of rooms.values()) {
    const connected = r.state.players.filter((p) => p.connected);
    if (connected.length === 0) continue;
    const host = r.state.players.find((p) => p.isHost) || connected[0];
    list.push({
      roomCode: r.state.roomCode,
      roomName: r.state.roomName,
      hostName: host.name,
      hostIp: r.state.hostIp,
      port: 45678,
      playerCount: connected.length,
      phase: r.state.phase,
    });
  }
  return list;
}

function broadcastRoomsList() {
  const list = getDiscoveredRooms();
  for (const clientId of sseClients.keys()) {
    if (!clientToRoom.has(clientId)) {
      sendSse(clientId, { type: 'ROOMS_LIST', rooms: list, hostIp: HOST_IP });
    }
  }
}

function broadcastRoom(internal) {
  for (const p of internal.state.players) {
    if (p.connected) {
      sendSse(p.id, { type: 'ROOM_STATE', room: internal.state, myPlayerId: p.id });
    }
  }
}

function clearTimers(internal) {
  if (internal.timers.wheel) clearTimeout(internal.timers.wheel);
  if (internal.timers.countdown) clearInterval(internal.timers.countdown);
  if (internal.timers.roundTimer) clearTimeout(internal.timers.roundTimer);
  if (internal.timers.submitGrace) clearTimeout(internal.timers.submitGrace);
  internal.timers = {};
}

function leaveRoom(clientId, isDisconnect = false) {
  const code = clientToRoom.get(clientId);
  if (!code) return;
  clientToRoom.delete(clientId);
  const internal = rooms.get(code);
  if (!internal) return;

  const idx = internal.state.players.findIndex((p) => p.id === clientId);
  if (idx !== -1) {
    const leaving = internal.state.players[idx];
    if (internal.state.phase === 'LOBBY' || !isDisconnect) {
      internal.state.players.splice(idx, 1);
    } else {
      leaving.connected = false;
    }
    if (leaving.isHost) {
      leaving.isHost = false;
      const next = internal.state.players.find((p) => p.connected);
      if (next) next.isHost = true;
    }
  }

  if (!internal.state.players.some((p) => p.connected)) {
    clearTimers(internal);
    rooms.delete(code);
  } else {
    broadcastRoom(internal);
  }

  if (!isDisconnect) {
    sendSse(clientId, { type: 'ROOM_LEFT', rooms: getDiscoveredRooms(), hostIp: HOST_IP });
  }
  broadcastRoomsList();
}

function lockRound(internal, stoppedByPlayerName) {
  if (internal.state.phase !== 'PLAYING') return;
  clearTimers(internal);
  internal.state.stoppedByPlayerName = stoppedByPlayerName;

  for (const p of internal.state.players) {
    if (p.connected) {
      sendSse(p.id, { type: 'ROUND_LOCKED', stoppedByPlayerName });
    }
  }

  internal.timers.submitGrace = setTimeout(() => {
    internal.timers.submitGrace = null;
    enterReview(internal, stoppedByPlayerName);
  }, 450);
}

function enterReview(internal, stoppedByPlayerName) {
  internal.state.phase = 'REVIEW';
  const letter = internal.state.currentLetter || 'أ';
  const { byCategory, roundPointsByPlayer } = computeScores(
    internal.state.players,
    internal.state.settings.categories,
    letter,
    internal.answersByPlayer,
    internal.rejectedKeys,
  );
  internal.state.review = {
    roundNumber: internal.state.currentRound,
    letter,
    stoppedByPlayerName,
    byCategory,
    roundPointsByPlayer,
  };
  broadcastRoom(internal);
}

function recomputeReview(internal) {
  if (!internal.state.review) return;
  const { byCategory, roundPointsByPlayer } = computeScores(
    internal.state.players,
    internal.state.settings.categories,
    internal.state.review.letter,
    internal.answersByPlayer,
    internal.rejectedKeys,
  );
  internal.state.review.byCategory = byCategory;
  internal.state.review.roundPointsByPlayer = roundPointsByPlayer;
}

function startPlaying(internal) {
  clearTimers(internal);
  internal.answersByPlayer = {};
  internal.rejectedKeys = new Set();
  internal.state.review = null;
  internal.state.stoppedByPlayerName = null;
  internal.state.phase = 'PLAYING';
  internal.state.roundStartedAt = Date.now();
  for (const p of internal.state.players) {
    p.filledCount = 0;
    p.submitted = false;
    internal.answersByPlayer[p.id] = {};
  }
  if (internal.state.settings.roundTimerSeconds > 0) {
    internal.timers.roundTimer = setTimeout(() => {
      internal.timers.roundTimer = null;
      lockRound(internal, 'انتهى الوقت');
    }, internal.state.settings.roundTimerSeconds * 1000);
  }
  broadcastRoom(internal);
}

function handleAction(clientId, body) {
  const type = body && body.type;
  if (!clientId || !type) return { ok: false, error: 'طلب غير صالح' };

  if (type === 'DISCOVER_ROOMS') {
    sendSse(clientId, { type: 'ROOMS_LIST', rooms: getDiscoveredRooms(), hostIp: HOST_IP });
    return { ok: true };
  }

  if (type === 'CREATE_ROOM') {
    const name = String(body.playerName || '').trim().slice(0, 24);
    if (!name) return { ok: false, error: 'يرجى إدخال اسم اللاعب أولاً' };
    leaveRoom(clientId, false);

    let code = String(Math.floor(1000 + Math.random() * 9000));
    while (rooms.has(code)) code = String(Math.floor(1000 + Math.random() * 9000));
    const roomName = String(body.roomName || '').trim().slice(0, 32) || `طاولة ${name}`;

    const internal = {
      state: {
        roomCode: code,
        roomName,
        hostIp: HOST_IP,
        phase: 'LOBBY',
        settings: {
          totalRounds: 5,
          roundTimerSeconds: 0,
          allowStopAfterTenSeconds: true,
          categories: [...DEFAULT_CATEGORIES],
        },
        players: [
          {
            id: clientId,
            name,
            isHost: true,
            connected: true,
            totalScore: 0,
            lastRoundScore: 0,
            filledCount: 0,
            submitted: false,
          },
        ],
        currentRound: 0,
        usedLetters: [],
        currentLetter: null,
        wheelSpinToken: 0,
        wheelTargetIndex: null,
        countdownSeconds: 3,
        roundStartedAt: 0,
        stoppedByPlayerName: null,
        review: null,
      },
      answersByPlayer: {},
      rejectedKeys: new Set(),
      timers: {},
    };
    rooms.set(code, internal);
    clientToRoom.set(clientId, code);
    broadcastRoom(internal);
    broadcastRoomsList();
    return { ok: true, roomCode: code };
  }

  if (type === 'JOIN_ROOM') {
    const name = String(body.playerName || '').trim().slice(0, 24);
    const code = String(body.roomCode || '').trim();
    if (!name) return { ok: false, error: 'يرجى إدخال اسم اللاعب أولاً' };
    if (!code) return { ok: false, error: 'يرجى إدخال كود الغرفة (4 أرقام)' };
    const internal = rooms.get(code);
    if (!internal) return { ok: false, error: `لم يتم العثور على غرفة بالكود ${code}` };

    leaveRoom(clientId, false);
    const existing = internal.state.players.find((p) => p.id === clientId);
    if (existing) {
      existing.name = name;
      existing.connected = true;
    } else {
      internal.state.players.push({
        id: clientId,
        name,
        isHost: false,
        connected: true,
        totalScore: 0,
        lastRoundScore: 0,
        filledCount: 0,
        submitted: false,
      });
    }
    clientToRoom.set(clientId, code);
    broadcastRoom(internal);
    broadcastRoomsList();
    return { ok: true };
  }

  if (type === 'LEAVE_ROOM') {
    leaveRoom(clientId, false);
    return { ok: true };
  }

  const code = clientToRoom.get(clientId);
  const internal = code ? rooms.get(code) : null;
  if (!internal) return { ok: false, error: 'لست داخل غرفة حالياً' };

  const me = internal.state.players.find((p) => p.id === clientId);
  if (!me) return { ok: false, error: 'اللاعب غير موجود في الغرفة' };

  if (type === 'UPDATE_SETTINGS') {
    if (!me.isHost || internal.state.phase !== 'LOBBY') return { ok: false };
    const s = body.settings || {};
    const cur = internal.state.settings;
    if (typeof s.totalRounds === 'number') {
      cur.totalRounds = Math.max(1, Math.min(20, Math.round(s.totalRounds)));
    }
    if (typeof s.roundTimerSeconds === 'number') {
      cur.roundTimerSeconds = Math.max(0, Math.min(300, Math.round(s.roundTimerSeconds)));
    }
    if (typeof s.allowStopAfterTenSeconds === 'boolean') {
      cur.allowStopAfterTenSeconds = s.allowStopAfterTenSeconds;
    }
    if (Array.isArray(s.categories)) {
      const cleaned = [...new Set(s.categories.map((c) => String(c).trim().slice(0, 24)).filter(Boolean))].slice(0, 12);
      if (cleaned.length >= 2) cur.categories = cleaned;
    }
    broadcastRoom(internal);
    return { ok: true };
  }

  if (type === 'START_GAME') {
    if (!me.isHost || internal.state.phase !== 'LOBBY') return { ok: false };
    clearTimers(internal);
    internal.state.currentRound = 1;
    internal.state.usedLetters = [];
    internal.state.currentLetter = null;
    internal.state.wheelTargetIndex = null;
    internal.state.review = null;
    internal.state.stoppedByPlayerName = null;
    internal.state.phase = 'WHEEL';
    for (const p of internal.state.players) {
      p.totalScore = 0;
      p.lastRoundScore = 0;
      p.filledCount = 0;
      p.submitted = false;
    }
    broadcastRoom(internal);
    broadcastRoomsList();
    return { ok: true };
  }

  if (type === 'SPIN_WHEEL') {
    if (!me.isHost || internal.state.phase !== 'WHEEL' || internal.timers.wheel) return { ok: false };
    const used = new Set(internal.state.usedLetters);
    const available = ARABIC_ALPHABET.filter((l) => !used.has(l));
    const pool = available.length > 0 ? available : ARABIC_ALPHABET;
    const chosen = pool[Math.floor(Math.random() * pool.length)];
    internal.state.currentLetter = chosen;
    internal.state.wheelTargetIndex = ARABIC_ALPHABET.indexOf(chosen);
    internal.state.wheelSpinToken += 1;
    broadcastRoom(internal);

    internal.timers.wheel = setTimeout(() => {
      internal.timers.wheel = null;
      if (!internal.state.usedLetters.includes(chosen)) {
        internal.state.usedLetters.push(chosen);
      }
      internal.state.phase = 'COUNTDOWN';
      internal.state.countdownSeconds = 3;
      broadcastRoom(internal);

      internal.timers.countdown = setInterval(() => {
        internal.state.countdownSeconds -= 1;
        if (internal.state.countdownSeconds <= 0) {
          clearInterval(internal.timers.countdown);
          internal.timers.countdown = null;
          startPlaying(internal);
        } else {
          broadcastRoom(internal);
        }
      }, 900);
    }, 3850);
    return { ok: true };
  }

  if (type === 'UPDATE_DRAFT') {
    if (internal.state.phase !== 'PLAYING') return { ok: true };
    const answers = body.answers || {};
    const cleaned = {};
    let filled = 0;
    for (const cat of internal.state.settings.categories) {
      const val = String(answers[cat] || '').slice(0, 60);
      cleaned[cat] = val;
      if (val.trim()) filled += 1;
    }
    internal.answersByPlayer[clientId] = cleaned;
    if (me.filledCount !== filled) {
      me.filledCount = filled;
      broadcastRoom(internal);
    }
    return { ok: true };
  }

  if (type === 'TRIGGER_STOP') {
    if (internal.state.phase !== 'PLAYING') return { ok: true };
    const answers = body.answers || {};
    const cleaned = {};
    for (const cat of internal.state.settings.categories) {
      cleaned[cat] = String(answers[cat] || '').slice(0, 60);
    }
    internal.answersByPlayer[clientId] = cleaned;
    me.submitted = true;
    lockRound(internal, me.name);
    return { ok: true };
  }

  if (type === 'SUBMIT_ANSWERS') {
    const answers = body.answers || {};
    const cleaned = {};
    for (const cat of internal.state.settings.categories) {
      cleaned[cat] = String(answers[cat] || '').slice(0, 60);
    }
    internal.answersByPlayer[clientId] = cleaned;
    me.submitted = true;
    if (internal.state.phase === 'REVIEW') {
      recomputeReview(internal);
      broadcastRoom(internal);
    }
    return { ok: true };
  }

  if (type === 'TOGGLE_DISPUTE') {
    if (internal.state.phase !== 'REVIEW') return { ok: false };
    const key = `${body.category}::${body.targetPlayerId}`;
    if (internal.rejectedKeys.has(key)) internal.rejectedKeys.delete(key);
    else internal.rejectedKeys.add(key);
    recomputeReview(internal);
    broadcastRoom(internal);
    return { ok: true };
  }

  if (type === 'FINALIZE_REVIEW') {
    if (!me.isHost || internal.state.phase !== 'REVIEW' || !internal.state.review) return { ok: false };
    for (const p of internal.state.players) {
      const gained = internal.state.review.roundPointsByPlayer[p.id] || 0;
      p.lastRoundScore = gained;
      p.totalScore += gained;
    }
    internal.state.phase =
      internal.state.currentRound >= internal.state.settings.totalRounds ? 'GAME_OVER' : 'LEADERBOARD';
    broadcastRoom(internal);
    return { ok: true };
  }

  if (type === 'NEXT_ROUND') {
    if (!me.isHost || internal.state.phase !== 'LEADERBOARD') return { ok: false };
    internal.state.currentRound += 1;
    internal.state.currentLetter = null;
    internal.state.wheelTargetIndex = null;
    internal.state.review = null;
    internal.state.stoppedByPlayerName = null;
    internal.state.phase = 'WHEEL';
    for (const p of internal.state.players) {
      p.filledCount = 0;
      p.submitted = false;
    }
    broadcastRoom(internal);
    return { ok: true };
  }

  if (type === 'RESET_GAME') {
    if (!me.isHost) return { ok: false };
    clearTimers(internal);
    internal.answersByPlayer = {};
    internal.rejectedKeys = new Set();
    internal.state.phase = 'LOBBY';
    internal.state.currentRound = 0;
    internal.state.usedLetters = [];
    internal.state.currentLetter = null;
    internal.state.wheelTargetIndex = null;
    internal.state.review = null;
    internal.state.stoppedByPlayerName = null;
    for (const p of internal.state.players) {
      p.totalScore = 0;
      p.lastRoundScore = 0;
      p.filledCount = 0;
      p.submitted = false;
    }
    broadcastRoom(internal);
    broadcastRoomsList();
    return { ok: true };
  }

  return { ok: false };
}

// ============================================================================
// INTERACTIVE ANDROID SCREEN PREVIEW (MATERIAL 3 ARABIC RTL)
// Matches every screen of app/src/main/java/com/autobuscomplete/ui/screens/*
// ============================================================================

const ANDROID_PREVIEW_HTML = `<!doctype html>
<html lang="ar" dir="rtl">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
  <title>أتوبيس كومبليت — معاينة شاشة أندرويد</title>
  <link rel="preconnect" href="https://fonts.googleapis.com" />
  <link rel="preconnect" href="https://fonts.gstatic.com" crossorigin />
  <link href="https://fonts.googleapis.com/css2?family=Cairo:wght@600;700;800;900&family=JetBrains+Mono:wght@600;700&family=Tajawal:wght@400;500;700&display=swap" rel="stylesheet" />
  <style>
    :root {
      --canvas: #12100E;
      --surface: #1C1815;
      --surface-elev: #26201C;
      --border: #3A322B;
      --amber: #F59E0B;
      --teal: #14B8A6;
      --crimson: #EF4444;
      --text: #F5EFE6;
      --muted: #A89F94;
    }
    * { box-sizing: border-box; margin: 0; padding: 0; -webkit-tap-highlight-color: transparent; }
    body {
      font-family: 'Tajawal', system-ui, sans-serif;
      background: radial-gradient(circle at top, #1F1914 0%, #0C0A09 70%);
      color: var(--text);
      min-height: 100vh;
      display: flex;
      flex-direction: column;
      align-items: center;
      padding: 16px 12px 24px;
    }
    h1, h2, h3, .font-display { font-family: 'Cairo', system-ui, sans-serif; }
    .mono { font-family: 'JetBrains Mono', monospace; font-variant-numeric: tabular-nums; }

    /* Compact Device Switcher Bar */
    .stage-bar {
      width: 100%;
      max-width: 920px;
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 12px;
      margin-bottom: 14px;
    }
    .stage-title {
      font-family: 'Cairo', sans-serif;
      font-size: 15px;
      font-weight: 800;
      color: var(--amber);
    }
    .stage-actions { display: flex; gap: 8px; }
    .stage-btn {
      min-height: 36px;
      padding: 0 12px;
      border-radius: 10px;
      border: 1px solid var(--border);
      background: var(--surface);
      color: var(--text);
      font-family: 'Cairo', sans-serif;
      font-size: 12px;
      font-weight: 700;
      cursor: pointer;
      transition: background 150ms, border-color 150ms;
    }
    .stage-btn:hover { border-color: var(--amber); }
    .stage-btn.active { background: rgba(20, 184, 166, 0.16); border-color: var(--teal); color: #5EEAD4; }

    /* Android Device Stage */
    .devices-stage {
      width: 100%;
      max-width: 920px;
      display: flex;
      justify-content: center;
      gap: 24px;
      flex-wrap: wrap;
    }
    .android-frame {
      width: 100%;
      max-width: 412px;
      height: min(820px, calc(100vh - 82px));
      min-height: 620px;
      background: var(--canvas);
      border: 3px solid #352D27;
      border-radius: 34px;
      box-shadow: 0 28px 65px rgba(0, 0, 0, 0.72), inset 0 0 0 1px rgba(255, 255, 255, 0.04);
      display: flex;
      flex-direction: column;
      overflow: hidden;
      position: relative;
    }
    @media (max-width: 520px) {
      body { padding: 0; background: var(--canvas); }
      .stage-bar { display: none; }
      .android-frame {
        max-width: 100%;
        height: 100dvh;
        min-height: 100dvh;
        border: 0;
        border-radius: 0;
        box-shadow: none;
      }
    }

    /* Android Status Bar */
    .status-bar {
      height: 34px;
      padding: 0 20px;
      background: var(--canvas);
      display: flex;
      align-items: center;
      justify-content: space-between;
      font-size: 11px;
      color: var(--muted);
      border-bottom: 1px solid #1E1915;
      flex-shrink: 0;
    }
    .status-bar .device-label { font-family: 'Cairo', sans-serif; font-weight: 700; color: #D8CEC2; }

    /* Screen Container */
    .screen {
      flex: 1;
      min-height: 0;
      overflow-y: auto;
      display: flex;
      flex-direction: column;
    }
    .pad { padding: 18px; display: flex; flex-direction: column; gap: 14px; }

    /* Material 3 Cards & Controls */
    .card {
      background: var(--surface);
      border: 1px solid var(--border);
      border-radius: 18px;
      padding: 15px;
      display: flex;
      flex-direction: column;
      gap: 11px;
    }
    .row { display: flex; align-items: center; justify-content: space-between; gap: 10px; }
    .row-start { display: flex; align-items: center; gap: 10px; }
    .col { display: flex; flex-direction: column; gap: 3px; }
    .flex-1 { flex: 1; min-width: 0; }

    .m3-title { font-family: 'Cairo', sans-serif; font-size: 28px; font-weight: 900; color: var(--amber); line-height: 1.2; }
    .m3-h2 { font-family: 'Cairo', sans-serif; font-size: 18px; font-weight: 800; color: var(--text); }
    .m3-h3 { font-family: 'Cairo', sans-serif; font-size: 15px; font-weight: 700; color: var(--text); }
    .m3-muted { font-size: 13px; color: var(--muted); line-height: 1.5; }

    .m3-input {
      width: 100%;
      min-height: 48px;
      padding: 0 14px;
      border-radius: 14px;
      border: 1px solid #473D35;
      background: #14110F;
      color: var(--text);
      font-family: inherit;
      font-size: 15px;
      outline: none;
      transition: border-color 140ms;
    }
    .m3-input:focus { border-color: var(--amber); }
    .m3-input.err { border-color: var(--crimson); }
    .m3-input.ok { border-color: var(--teal); }
    .m3-input:disabled { opacity: 0.6; cursor: not-allowed; }
    .m3-label { font-size: 13px; font-weight: 700; color: #DDD4C8; margin-bottom: 5px; display: block; }

    .btn {
      min-height: 50px;
      padding: 0 16px;
      border: 0;
      border-radius: 14px;
      font-family: 'Cairo', sans-serif;
      font-size: 15px;
      font-weight: 800;
      cursor: pointer;
      display: inline-flex;
      align-items: center;
      justify-content: center;
      gap: 8px;
      transition: transform 110ms, opacity 140ms, background 140ms;
    }
    .btn:active:not(:disabled) { transform: scale(0.98); }
    .btn:disabled { opacity: 0.45; cursor: not-allowed; }
    .btn-full { width: 100%; }
    .btn-amber { background: var(--amber); color: #12100E; }
    .btn-teal { background: var(--teal); color: #052623; }
    .btn-crimson { background: var(--crimson); color: #FFFFFF; box-shadow: 0 6px 20px rgba(239, 68, 68, 0.32); }
    .btn-surface { background: var(--surface-elev); color: var(--text); border: 1px solid var(--border); }
    .btn-sm { min-height: 38px; padding: 0 12px; font-size: 13px; border-radius: 11px; }
    .btn-icon { width: 42px; height: 42px; min-height: 42px; padding: 0; border-radius: 12px; }

    .tabs { display: grid; grid-template-columns: 1fr 1fr; gap: 8px; }
    .sub-row {
      background: var(--surface-elev);
      border: 1px solid #322A24;
      border-radius: 13px;
      padding: 11px 13px;
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 10px;
    }
    .sub-row.rejected { background: rgba(239, 68, 68, 0.12); border-color: rgba(239, 68, 68, 0.35); }
    .error-box {
      background: rgba(239, 68, 68, 0.14);
      border: 1px solid rgba(239, 68, 68, 0.45);
      border-radius: 14px;
      padding: 11px 13px;
      font-size: 13px;
      color: #FECACA;
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 8px;
    }
    .chips { display: flex; flex-wrap: wrap; gap: 7px; }
    .chip {
      min-height: 36px;
      padding: 0 12px;
      border-radius: 10px;
      border: 1px solid var(--border);
      background: var(--surface-elev);
      color: var(--text);
      font-family: 'Cairo', sans-serif;
      font-size: 13px;
      font-weight: 700;
      display: inline-flex;
      align-items: center;
      gap: 6px;
      cursor: pointer;
    }
    .chip.active { background: var(--amber); color: #12100E; border-color: var(--amber); }
    .chip-x { background: transparent; border: 0; color: var(--muted); font-size: 15px; cursor: pointer; padding: 0 2px; }
    .chip-x:hover { color: var(--crimson); }

    .letter-tile {
      width: 58px;
      height: 58px;
      border-radius: 16px;
      background: var(--amber);
      color: #12100E;
      font-family: 'Cairo', sans-serif;
      font-size: 32px;
      font-weight: 900;
      display: flex;
      align-items: center;
      justify-content: center;
      flex-shrink: 0;
    }

    .sticky-top {
      position: sticky;
      top: 0;
      z-index: 10;
      background: rgba(28, 24, 21, 0.96);
      border-bottom: 1px solid var(--border);
      padding: 12px 16px;
    }
    .sticky-bottom {
      position: sticky;
      bottom: 0;
      z-index: 10;
      background: rgba(28, 24, 21, 0.96);
      border-top: 1px solid var(--border);
      padding: 12px 16px;
    }
    .divider { height: 1px; background: var(--border); margin: 4px 0; }
    .line-through { text-decoration: line-through; color: var(--muted); }

    /* Android Nav Bar Indicator */
    .android-nav {
      height: 22px;
      background: var(--canvas);
      display: flex;
      align-items: center;
      justify-content: center;
      flex-shrink: 0;
    }
    .android-pill { width: 108px; height: 4px; border-radius: 99px; background: #463D35; }

    @keyframes buzz {
      0%, 100% { transform: translateX(0); }
      20% { transform: translateX(-6px); }
      40% { transform: translateX(6px); }
      60% { transform: translateX(-4px); }
      80% { transform: translateX(4px); }
    }
    .buzz { animation: buzz 0.42s ease; }

    .scroll-row { display: flex; gap: 7px; overflow-x: auto; padding-bottom: 2px; }
    .scroll-row::-webkit-scrollbar { height: 0; }
    .screen::-webkit-scrollbar { width: 4px; }
    .screen::-webkit-scrollbar-thumb { background: #3A322B; border-radius: 99px; }

    .countdown-wrap {
      flex: 1;
      display: flex;
      flex-direction: column;
      align-items: center;
      justify-content: center;
      gap: 16px;
      padding: 24px;
      text-align: center;
    }
    .countdown-letter {
      width: 112px;
      height: 112px;
      border-radius: 28px;
      border: 2px solid var(--amber);
      background: var(--surface);
      display: flex;
      align-items: center;
      justify-content: center;
      font-family: 'Cairo', sans-serif;
      font-size: 62px;
      font-weight: 900;
      color: var(--amber);
    }
    .countdown-num {
      font-family: 'JetBrains Mono', monospace;
      font-size: 84px;
      font-weight: 700;
      color: var(--teal);
      line-height: 1;
    }

    @keyframes trophyBounce {
      0%, 100% { transform: scale(0.95) rotate(-3deg); }
      50% { transform: scale(1.12) rotate(3deg); }
    }
    @keyframes popIn {
      0% { opacity: 0; transform: scale(0.82) translateY(14px); }
      100% { opacity: 1; transform: scale(1) translateY(0); }
    }
    .celebration-wrap {
      position: relative;
      flex: 1;
      display: flex;
      flex-direction: column;
      align-items: center;
      justify-content: space-between;
      padding: 28px 20px 24px;
      overflow: hidden;
      text-align: center;
    }
    .confetti-canvas {
      position: absolute;
      inset: 0;
      width: 100%;
      height: 100%;
      pointer-events: none;
      z-index: 1;
    }
    .celebration-content {
      position: relative;
      z-index: 2;
      width: 100%;
      flex: 1;
      display: flex;
      flex-direction: column;
      align-items: center;
      justify-content: center;
      gap: 14px;
      animation: popIn 0.55s cubic-bezier(0.2, 0.9, 0.25, 1);
    }
    .trophy-icon {
      font-size: 76px;
      line-height: 1;
      animation: trophyBounce 1.5s ease-in-out infinite;
      filter: drop-shadow(0 8px 22px rgba(245, 158, 11, 0.45));
    }
    .winner-card {
      width: 100%;
      background: rgba(28, 24, 21, 0.92);
      border: 2px solid var(--amber);
      border-radius: 22px;
      padding: 22px 18px;
      box-shadow: 0 0 36px rgba(245, 158, 11, 0.18);
      display: flex;
      flex-direction: column;
      align-items: center;
      gap: 10px;
    }
    .winner-name {
      font-family: 'Cairo', sans-serif;
      font-size: 32px;
      font-weight: 900;
      color: var(--amber);
      line-height: 1.25;
    }
    .winner-score {
      font-family: 'Cairo', sans-serif;
      font-size: 28px;
      font-weight: 900;
      color: var(--text);
    }
  </style>
</head>
<body>
  <div class="stage-bar">
    <div class="stage-title">أتوبيس كومبليت — شاشة أندرويد التفاعلية</div>
    <div class="stage-actions">
      <button type="button" id="btn-single" class="stage-btn active">جهاز أندرويد واحد</button>
      <button type="button" id="btn-dual" class="stage-btn">اختبار جهازين (مضيف + صديق)</button>
    </div>
  </div>

  <div id="stage" class="devices-stage"></div>

  <script>
    const ALPHABET = ${JSON.stringify(ARABIC_ALPHABET)};
    const SUGGESTED = ${JSON.stringify(SUGGESTED_CATEGORIES)};

    // Web Audio API Buzzer / Ticks / Fanfare (matches BuzzerFeedback.kt)
    const AudioFX = (() => {
      let ctx = null;
      let muted = false;
      function getCtx() {
        if (muted) return null;
        if (!ctx) {
          const AC = window.AudioContext || window.webkitAudioContext;
          if (!AC) return null;
          ctx = new AC();
        }
        if (ctx.state === 'suspended') ctx.resume().catch(() => {});
        return ctx;
      }
      return {
        isMuted: () => muted,
        toggleMute: () => { muted = !muted; return muted; },
        tick() {
          const c = getCtx(); if (!c) return;
          const o = c.createOscillator(), g = c.createGain(), t = c.currentTime;
          o.type = 'triangle'; o.frequency.setValueAtTime(620, t); o.frequency.exponentialRampToValueAtTime(300, t + 0.04);
          g.gain.setValueAtTime(0.07, t); g.gain.exponentialRampToValueAtTime(0.001, t + 0.045);
          o.connect(g).connect(c.destination); o.start(t); o.stop(t + 0.05);
        },
        reveal() {
          if (navigator.vibrate) try { navigator.vibrate([50]); } catch {}
          const c = getCtx(); if (!c) return;
          const t = c.currentTime;
          [587.33, 880].forEach((f, idx) => {
            const o = c.createOscillator(), g = c.createGain();
            o.type = 'sine'; o.frequency.setValueAtTime(f, t + idx * 0.08);
            g.gain.setValueAtTime(0.11, t + idx * 0.08); g.gain.exponentialRampToValueAtTime(0.001, t + idx * 0.08 + 0.24);
            o.connect(g).connect(c.destination); o.start(t + idx * 0.08); o.stop(t + idx * 0.08 + 0.26);
          });
        },
        fanfare() {
          if (navigator.vibrate) try { navigator.vibrate([80, 50, 80, 50, 160]); } catch {}
          const c = getCtx(); if (!c) return;
          const t = c.currentTime;
          [523.25, 659.25, 783.99, 1046.5].forEach((f, idx) => {
            const o = c.createOscillator(), g = c.createGain();
            o.type = 'triangle'; o.frequency.setValueAtTime(f, t + idx * 0.11);
            g.gain.setValueAtTime(0.11, t + idx * 0.11); g.gain.exponentialRampToValueAtTime(0.001, t + idx * 0.11 + 0.42);
            o.connect(g).connect(c.destination); o.start(t + idx * 0.11); o.stop(t + idx * 0.11 + 0.45);
          });
        },
        countdown(go) {
          if (navigator.vibrate) try { navigator.vibrate(go ? [110] : [40]); } catch {}
          const c = getCtx(); if (!c) return;
          const o = c.createOscillator(), g = c.createGain(), t = c.currentTime;
          o.type = 'sine'; o.frequency.setValueAtTime(go ? 880 : 520, t);
          g.gain.setValueAtTime(0.12, t); g.gain.exponentialRampToValueAtTime(0.001, t + (go ? 0.25 : 0.12));
          o.connect(g).connect(c.destination); o.start(t); o.stop(t + (go ? 0.27 : 0.14));
        },
        buzzer() {
          if (navigator.vibrate) try { navigator.vibrate([140, 60, 240]); } catch {}
          const c = getCtx(); if (!c) return;
          const t = c.currentTime;
          [220, 277.18].forEach((f) => {
            const o = c.createOscillator(), g = c.createGain();
            o.type = 'sawtooth'; o.frequency.setValueAtTime(f, t); o.frequency.linearRampToValueAtTime(f * 0.92, t + 0.4);
            g.gain.setValueAtTime(0.09, t); g.gain.exponentialRampToValueAtTime(0.001, t + 0.42);
            o.connect(g).connect(c.destination); o.start(t); o.stop(t + 0.44);
          });
        }
      };
    })();

    function normAr(s) {
      return String(s || '').trim()
        .replace(/[\\u064B-\\u065F\\u0670\\u0640]/g, '')
        .replace(/[أإآٱ]/g, 'ا')
        .replace(/ة/g, 'ه')
        .replace(/ى/g, 'ي')
        .replace(/\\s+/g, ' ')
        .toLowerCase();
    }
    function startsOk(val, letter) {
      const a = normAr(val), l = normAr(letter).charAt(0);
      return Boolean(a && l && a.charAt(0) === l);
    }
    function esc(s) {
      return String(s ?? '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
    }

    function buildWheelSvg(usedLetters, revealedLetter, rotationDeg) {
      const size = 278, cx = size / 2, cy = size / 2, r = size / 2 - 14, lr = r * 0.81;
      const slice = 360 / ALPHABET.length;
      const usedSet = new Set(usedLetters || []);
      const isRevealed = Boolean(revealedLetter);
      const rot = Number(rotationDeg || 0);
      let slices = '';
      let labels = '';
      ALPHABET.forEach((ltr, idx) => {
        const sDeg = idx * slice, eDeg = sDeg + slice;
        const sRad = (sDeg * Math.PI) / 180, eRad = (eDeg * Math.PI) / 180;
        const x1 = cx + r * Math.cos(sRad), y1 = cy + r * Math.sin(sRad);
        const x2 = cx + r * Math.cos(eRad), y2 = cy + r * Math.sin(eRad);
        const worldRad = ((sDeg + slice / 2 + rot) * Math.PI) / 180;
        const lx = cx + lr * Math.cos(worldRad), ly = cy + lr * Math.sin(worldRad);
        const isUsed = usedSet.has(ltr);
        const fill = isUsed ? '#151210' : (idx % 2 === 0 ? '#27201B' : '#1D1815');
        const tFill = isUsed ? '#524940' : (idx % 2 === 0 ? '#F59E0B' : '#F5EFE6');
        slices += \`<path d="M \${cx} \${cy} L \${x1.toFixed(1)} \${y1.toFixed(1)} A \${r} \${r} 0 0 1 \${x2.toFixed(1)} \${y2.toFixed(1)} Z" fill="\${fill}" stroke="#3A322B" stroke-width="1" />\`;
        labels += \`<text data-wheel-idx="\${idx}" x="\${lx.toFixed(1)}" y="\${ly.toFixed(1)}" fill="\${tFill}" font-size="11.5" font-weight="800" font-family="Cairo,sans-serif" text-anchor="middle" dominant-baseline="central">\${ltr}</text>\`;
      });
      return \`
        <div style="position:relative;width:\${size}px;height:\${size}px;margin:0 auto;">
          <svg width="26" height="30" viewBox="0 0 30 34" style="position:absolute;top:-2px;left:50%;transform:translateX(-50%);z-index:2;">
            <path d="M15 32 L3 6 Q15 0 27 6 Z" fill="#14B8A6" stroke="#12100E" stroke-width="2.5" />
          </svg>
          <svg width="\${size}" height="\${size}" viewBox="0 0 \${size} \${size}">
            <g class="wheel-rotor" transform="rotate(\${rot.toFixed(2)} \${cx} \${cy})">
              \${slices}
            </g>
            <g class="wheel-labels">
              \${labels}
            </g>
            <circle cx="\${cx}" cy="\${cy}" r="\${r}" fill="none" stroke="#F59E0B" stroke-width="4" />
            <circle data-role="wheel-hub-ring" cx="\${cx}" cy="\${cy}" r="34" fill="\${isRevealed ? '#261E14' : '#12100E'}" stroke="\${isRevealed ? '#14B8A6' : '#F59E0B'}" stroke-width="\${isRevealed ? '4' : '3'}" />
            <text data-role="wheel-hub-letter" x="\${cx}" y="\${cy}" fill="\${isRevealed ? '#F59E0B' : '#A89F94'}" font-size="\${isRevealed ? '28' : '24'}" font-weight="900" font-family="Cairo,sans-serif" text-anchor="middle" dominant-baseline="central">\${esc(revealedLetter || '؟')}</text>
          </svg>
        </div>\`;
    }

    // Independent Android Device Controller (each connects to real /api/stream SSE)
    function createAndroidDevice(container, opts) {
      const storageKey = 'autobus_complete_player_name_' + opts.id;
      function loadSavedName() {
        try {
          const saved = window.localStorage.getItem(storageKey);
          if (saved && saved.trim()) return saved.slice(0, 24);
        } catch {}
        return opts.defaultName || '';
      }
      function savePlayerName(val) {
        try {
          const clean = String(val || '').trim().slice(0, 24);
          if (clean) window.localStorage.setItem(storageKey, clean);
          else window.localStorage.removeItem(storageKey);
        } catch {}
      }

      const state = {
        clientId: '',
        hostIp: '${HOST_IP}',
        tab: opts.defaultTab || 'host',
        playerName: loadSavedName(),
        roomName: '',
        manualIp: '${HOST_IP}',
        manualCode: '',
        newCategory: '',
        reviewFilter: 'ALL',
        discoveredRooms: [],
        room: null,
        myPlayerId: '',
        localAnswers: {},
        inputsLocked: false,
        elapsed: 0,
        error: null,
        copied: false,
        wheelRotation: 0,
        wheelSpinning: false,
        wheelRevealedLetter: null,
        lastSpinToken: 0,
        showCelebration: false,
        prevPhase: null,
        prevCountdown: null,
      };

      const frame = document.createElement('section');
      frame.className = 'android-frame';
      frame.innerHTML = \`
        <div class="status-bar">
          <span class="device-label">\${esc(opts.label)}</span>
          <span class="mono" data-role="status-meta">Wi-Fi</span>
        </div>
        <div class="screen" data-role="screen"></div>
        <div class="android-nav"><div class="android-pill"></div></div>
      \`;
      container.appendChild(frame);

      const screenEl = frame.querySelector('[data-role="screen"]');
      const metaEl = frame.querySelector('[data-role="status-meta"]');
      let elapsedTimer = null;
      let revealTimer = null;
      let wheelRaf = null;
      let confettiRaf = null;
      let es = null;

      function stopWheelAnim() {
        if (wheelRaf) {
          cancelAnimationFrame(wheelRaf);
          wheelRaf = null;
        }
      }

      function stopConfetti() {
        if (confettiRaf) {
          cancelAnimationFrame(confettiRaf);
          confettiRaf = null;
        }
      }

      function animateWheelSpin(fromDeg, toDeg, durationMs, onDone) {
        stopWheelAnim();
        const rotor = screenEl.querySelector('.wheel-rotor');
        const labelEls = Array.from(screenEl.querySelectorAll('[data-wheel-idx]'));
        if (!rotor) {
          onDone?.();
          return;
        }
        const cx = 139, cy = 139, lr = (139 - 14) * 0.81;
        const slice = 360 / ALPHABET.length;
        const start = performance.now();

        function frameStep(now) {
          const t = Math.min(1, (now - start) / durationMs);
          const eased = 1 - Math.pow(1 - t, 3.6);
          const curDeg = fromDeg + (toDeg - fromDeg) * eased;
          rotor.setAttribute('transform', \`rotate(\${curDeg.toFixed(2)} \${cx} \${cy})\`);
          for (let i = 0; i < labelEls.length; i++) {
            const rad = ((i * slice + slice / 2 + curDeg) * Math.PI) / 180;
            labelEls[i].setAttribute('x', (cx + lr * Math.cos(rad)).toFixed(1));
            labelEls[i].setAttribute('y', (cy + lr * Math.sin(rad)).toFixed(1));
          }
          if (t < 1) {
            wheelRaf = requestAnimationFrame(frameStep);
          } else {
            wheelRaf = null;
            onDone?.();
          }
        }
        wheelRaf = requestAnimationFrame(frameStep);
      }

      async function sendAction(payload) {
        if (!state.clientId) return;
        const res = await fetch('/api/action', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ clientId: state.clientId, ...payload }),
        });
        const data = await res.json().catch(() => ({}));
        if (!data.ok && data.error) {
          state.error = data.error;
          render();
        }
      }

      function startElapsedLoop() {
        clearInterval(elapsedTimer);
        elapsedTimer = setInterval(() => {
          if (!state.room || state.room.phase !== 'PLAYING' || state.inputsLocked) return;
          const nextSec = Math.max(0, Math.floor((Date.now() - state.room.roundStartedAt) / 1000));
          if (nextSec !== state.elapsed) {
            state.elapsed = nextSec;
            updateActiveTimerAndStopBtn();
          }
        }, 400);
      }

      function updateActiveTimerAndStopBtn() {
        const timerEl = screenEl.querySelector('[data-role="timer-val"]');
        const stopBtn = screenEl.querySelector('[data-role="stop-btn"]');
        if (!state.room || state.room.phase !== 'PLAYING') return;
        const limit = state.room.settings.roundTimerSeconds;
        if (timerEl) {
          timerEl.textContent = limit > 0 ? Math.max(0, limit - state.elapsed) + 'ث' : state.elapsed + 'ث';
        }
        if (stopBtn) {
          const cats = state.room.settings.categories;
          const filled = cats.filter((c) => String(state.localAnswers[c] || '').trim().length > 0).length;
          const allFilled = cats.length > 0 && filled === cats.length;
          const canStop = !state.inputsLocked && (allFilled || (state.room.settings.allowStopAfterTenSeconds && state.elapsed >= 10));
          stopBtn.disabled = !canStop;
          stopBtn.className = 'btn btn-full ' + (canStop ? 'btn-crimson' : 'btn-surface');
          stopBtn.textContent = state.inputsLocked
            ? 'تم إيقاف الجولة — جاري التجميع...'
            : canStop
              ? 'ستوب! (STOP)'
              : state.room.settings.allowStopAfterTenSeconds
                ? \`املأ الخانات أو انتظر \${Math.max(1, 10 - state.elapsed)}ث\`
                : \`املأ جميع الخانات (\${filled}/\${cats.length})\`;
        }
      }

      function connectSSE() {
        es = new EventSource('/api/stream');
        es.onmessage = (ev) => {
          const msg = JSON.parse(ev.data);
          if (msg.type === 'CONNECTED') {
            state.clientId = msg.clientId;
            state.hostIp = msg.hostIp;
            state.manualIp = msg.hostIp;
            state.discoveredRooms = msg.rooms || [];
            render();
          } else if (msg.type === 'ROOMS_LIST') {
            state.discoveredRooms = msg.rooms || [];
            if (!state.room && state.tab === 'join') render();
          } else if (msg.type === 'ROOM_LEFT') {
            clearInterval(elapsedTimer);
            state.room = null;
            state.prevPhase = null;
            state.localAnswers = {};
            state.inputsLocked = false;
            state.discoveredRooms = msg.rooms || [];
            render();
          } else if (msg.type === 'ROUND_LOCKED') {
            state.inputsLocked = true;
            clearInterval(elapsedTimer);
            frame.classList.remove('buzz');
            void frame.offsetWidth;
            frame.classList.add('buzz');
            if (opts.playAudio) AudioFX.buzzer();
            sendAction({ type: 'SUBMIT_ANSWERS', answers: state.localAnswers });
            updateActiveTimerAndStopBtn();
            screenEl.querySelectorAll('input[data-cat]').forEach((el) => { el.disabled = true; });
          } else if (msg.type === 'ROOM_STATE') {
            const next = msg.room;
            const prev = state.prevPhase;
            state.room = next;
            state.myPlayerId = msg.myPlayerId;
            state.error = null;

            let shouldAnimateWheel = false;
            let spinFromDeg = state.wheelRotation;
            let spinTargetLetter = null;
            if (next.phase === 'WHEEL' && !next.currentLetter) {
              clearTimeout(revealTimer);
              stopWheelAnim();
              state.wheelRevealedLetter = null;
            }
            if (next.phase === 'WHEEL' && next.wheelSpinToken > state.lastSpinToken && next.wheelTargetIndex !== null) {
              state.lastSpinToken = next.wheelSpinToken;
              clearTimeout(revealTimer);
              stopWheelAnim();
              state.wheelRevealedLetter = null;
              const slice = 360 / ALPHABET.length;
              const curMod = ((state.wheelRotation % 360) + 360) % 360;
              const desired = (270 - (next.wheelTargetIndex * slice + slice / 2) + 360) % 360;
              const delta = (desired - curMod + 360) % 360;
              spinFromDeg = state.wheelRotation;
              state.wheelRotation += 360 * 5 + delta;
              state.wheelSpinning = true;
              shouldAnimateWheel = true;
              spinTargetLetter = next.currentLetter;
              if (opts.playAudio) {
                [90, 200, 320, 460, 620, 820, 1060, 1340, 1680, 2080, 2500].forEach((ms) => setTimeout(() => AudioFX.tick(), ms));
              }
            }

            if (next.phase === 'COUNTDOWN' && state.prevCountdown !== next.countdownSeconds) {
              state.prevCountdown = next.countdownSeconds;
              if (opts.playAudio) AudioFX.countdown(false);
            } else if (next.phase !== 'COUNTDOWN') {
              state.prevCountdown = null;
            }

            if (next.phase === 'PLAYING' && prev !== 'PLAYING') {
              state.localAnswers = {};
              state.inputsLocked = false;
              state.elapsed = 0;
              if (opts.playAudio) AudioFX.countdown(true);
              startElapsedLoop();
            } else if (next.phase !== 'PLAYING') {
              clearInterval(elapsedTimer);
            }

            if (next.phase === 'GAME_OVER' && prev !== 'GAME_OVER') {
              state.showCelebration = true;
              if (opts.playAudio) AudioFX.fanfare();
            } else if (next.phase !== 'GAME_OVER') {
              state.showCelebration = false;
            }

            state.prevPhase = next.phase;

            // Avoid clobbering focused inputs while typing during PLAYING
            if (next.phase === 'PLAYING' && prev === 'PLAYING') {
              const othersEl = screenEl.querySelector('[data-role="others-progress"]');
              if (othersEl) {
                const catsLen = next.settings.categories.length;
                const others = next.players.filter((p) => p.id !== state.myPlayerId && p.connected);
                othersEl.textContent = others.map((p) => \`\${p.name} (\${p.filledCount}/\${catsLen})\`).join(' · ');
              }
              return;
            }

            // Smooth wheel spin with upright Arabic letters via rAF; reveal letter only once stopped
            if (shouldAnimateWheel) {
              const targetDeg = state.wheelRotation;
              const targetLetter = spinTargetLetter;
              state.wheelRotation = spinFromDeg;
              state.wheelSpinning = false;
              render();
              state.wheelRotation = targetDeg;
              state.wheelSpinning = true;
              animateWheelSpin(spinFromDeg, targetDeg, 3000, () => {
                state.wheelSpinning = false;
                if (state.room && state.room.phase === 'WHEEL' && state.room.currentLetter === targetLetter) {
                  state.wheelRevealedLetter = targetLetter;
                  const hubText = screenEl.querySelector('[data-role="wheel-hub-letter"]');
                  const hubRing = screenEl.querySelector('[data-role="wheel-hub-ring"]');
                  const statusBanner = screenEl.querySelector('[data-role="wheel-status"]');
                  if (hubText) {
                    hubText.textContent = targetLetter;
                    hubText.setAttribute('fill', '#F59E0B');
                    hubText.setAttribute('font-size', '28');
                  }
                  if (hubRing) {
                    hubRing.setAttribute('fill', '#261E14');
                    hubRing.setAttribute('stroke', '#14B8A6');
                    hubRing.setAttribute('stroke-width', '4');
                  }
                  if (statusBanner) {
                    statusBanner.textContent = \`حرف الجولة هو: \${targetLetter}\`;
                  }
                  if (opts.playAudio) AudioFX.reveal();
                }
              });
              return;
            }

            render();
            if (prev !== next.phase) screenEl.scrollTop = 0;
          }
        };
      }

      function render() {
        stopWheelAnim();
        stopConfetti();
        metaEl.textContent = state.room ? \`غرفة \${state.room.roomCode}\` : \`Wi-Fi · \${state.hostIp}\`;
        if (!state.room) return renderHome();
        switch (state.room.phase) {
          case 'LOBBY': return renderLobby();
          case 'WHEEL':
          case 'COUNTDOWN': return renderWheelOrCountdown();
          case 'PLAYING': return renderPlaying();
          case 'REVIEW': return renderReview();
          case 'LEADERBOARD':
          case 'GAME_OVER': return renderLeaderboard();
        }
      }

      function renderHome() {
        const roomsHtml = state.discoveredRooms.length === 0
          ? \`<p class="m3-muted">جاري البحث تلقائياً عن غرف على نفس الواي فاي أو الهوتسبوت...</p>\`
          : state.discoveredRooms.map((r) => \`
              <div class="sub-row">
                <div class="col flex-1">
                  <strong style="font-size:14px;">\${esc(r.roomName)}</strong>
                  <span class="m3-muted" style="font-size:12px;">المضيف: \${esc(r.hostName)} · \${r.playerCount} لاعب · كود <span class="mono" style="color:var(--amber);">\${esc(r.roomCode)}</span></span>
                </div>
                <button type="button" class="btn btn-teal btn-sm" data-join-code="\${esc(r.roomCode)}">دخول</button>
              </div>\`).join('');

        screenEl.innerHTML = \`
          <div class="pad">
            <div class="row">
              <div class="col">
                <h1 class="m3-title">أتوبيس كومبليت</h1>
                <p class="m3-muted">لعب جماعي محلي عبر الواي فاي ونقطة الاتصال بدون إنترنت</p>
              </div>
              <button type="button" class="btn btn-surface btn-icon" data-action="mute" aria-label="الصوت">\${AudioFX.isMuted() ? '🔇' : '🔊'}</button>
            </div>

            \${state.error ? \`<div class="error-box"><span>\${esc(state.error)}</span><button type="button" class="chip-x" data-action="clear-err" style="color:var(--amber);font-size:13px;font-weight:700;">حسناً</button></div>\` : ''}

            <div class="card">
              <label class="m3-label" for="name-\${opts.id}">اسمك في اللعبة</label>
              <input id="name-\${opts.id}" class="m3-input" type="text" value="\${esc(state.playerName)}" placeholder="مثلاً: أحمد، سارة، كريم..." maxlength="24" data-bind="playerName" />
            </div>

            <div class="tabs">
              <button type="button" class="btn \${state.tab === 'host' ? 'btn-amber' : 'btn-surface'}" data-tab="host">إنشاء غرفة</button>
              <button type="button" class="btn \${state.tab === 'join' ? 'btn-teal' : 'btn-surface'}" data-tab="join">انضمام لغرفة</button>
            </div>

            \${state.tab === 'host' ? \`
              <div class="card">
                <h2 class="m3-h2">إعداد غرفة المضيف</h2>
                <div class="m3-muted">عنوان جهازك المحلي: <span class="mono" dir="ltr" style="color:var(--teal);">\${esc(state.hostIp)}</span></div>
                <div>
                  <label class="m3-label" for="rname-\${opts.id}">اسم الغرفة (اختياري)</label>
                  <input id="rname-\${opts.id}" class="m3-input" type="text" value="\${esc(state.roomName)}" placeholder="مثلاً: طاولة القهوة" maxlength="32" data-bind="roomName" />
                </div>
                <button type="button" class="btn btn-amber btn-full" data-action="create-room">إنشاء غرفة الآن</button>
              </div>
            \` : \`
              <div class="card">
                <div class="row">
                  <h2 class="m3-h2">الغرف القريبة على الشبكة</h2>
                  <button type="button" class="btn btn-surface btn-sm" data-action="refresh">تحديث</button>
                </div>
                \${roomsHtml}
                <div class="divider"></div>
                <h3 class="m3-h3">أو انضم يدوياً عبر IP وكود الغرفة</h3>
                <div>
                  <label class="m3-label" for="mip-\${opts.id}">عنوان IP للمضيف</label>
                  <input id="mip-\${opts.id}" class="m3-input mono" dir="ltr" type="text" value="\${esc(state.manualIp)}" placeholder="192.168.43.1" data-bind="manualIp" />
                </div>
                <div>
                  <label class="m3-label" for="mcode-\${opts.id}">كود الغرفة (4 أرقام)</label>
                  <input id="mcode-\${opts.id}" class="m3-input mono" dir="ltr" type="text" inputmode="numeric" value="\${esc(state.manualCode)}" placeholder="1234" maxlength="6" data-bind="manualCode" />
                </div>
                <button type="button" class="btn btn-teal btn-full" data-action="manual-join">انضمام يدوي</button>
              </div>
            \`}
          </div>\`;

        bindHomeEvents();
      }

      function bindHomeEvents() {
        screenEl.querySelectorAll('[data-bind]').forEach((el) => {
          el.addEventListener('input', (e) => {
            state[el.dataset.bind] = e.target.value;
            if (el.dataset.bind === 'playerName') savePlayerName(e.target.value);
          });
        });
        screenEl.querySelectorAll('[data-tab]').forEach((el) => {
          el.addEventListener('click', () => {
            state.tab = el.dataset.tab;
            if (state.tab === 'join') sendAction({ type: 'DISCOVER_ROOMS' });
            render();
          });
        });
        screenEl.querySelector('[data-action="mute"]')?.addEventListener('click', () => { AudioFX.toggleMute(); render(); });
        screenEl.querySelector('[data-action="clear-err"]')?.addEventListener('click', () => { state.error = null; render(); });
        screenEl.querySelector('[data-action="refresh"]')?.addEventListener('click', () => sendAction({ type: 'DISCOVER_ROOMS' }));
        screenEl.querySelector('[data-action="create-room"]')?.addEventListener('click', () => {
          savePlayerName(state.playerName);
          sendAction({ type: 'CREATE_ROOM', playerName: state.playerName, roomName: state.roomName });
        });
        screenEl.querySelector('[data-action="manual-join"]')?.addEventListener('click', () => {
          savePlayerName(state.playerName);
          sendAction({ type: 'JOIN_ROOM', roomCode: state.manualCode, playerName: state.playerName });
        });
        screenEl.querySelectorAll('[data-join-code]').forEach((btn) => {
          btn.addEventListener('click', () => {
            savePlayerName(state.playerName);
            sendAction({ type: 'JOIN_ROOM', roomCode: btn.dataset.joinCode, playerName: state.playerName });
          });
        });
      }

      function renderLobby() {
        const rm = state.room;
        const me = rm.players.find((p) => p.id === state.myPlayerId);
        const isHost = Boolean(me && me.isHost);
        const timerLabel = rm.settings.roundTimerSeconds === 0 ? 'بدون مؤقت' : rm.settings.roundTimerSeconds + ' ثانية';
        const remainingSuggestions = SUGGESTED.filter((s) => !rm.settings.categories.includes(s));

        screenEl.innerHTML = \`
          <div class="pad">
            <div class="row">
              <div class="col flex-1">
                <h1 class="m3-h2" style="font-size:22px;color:var(--amber);">\${esc(rm.roomName)}</h1>
                <div class="m3-muted" style="font-size:12px;">
                  IP: <span class="mono" dir="ltr" style="color:var(--teal);">\${esc(rm.hostIp)}</span> · كود: <strong class="mono" style="color:var(--amber);">\${esc(rm.roomCode)}</strong>
                  <button type="button" data-action="copy-code" style="background:none;border:0;color:var(--amber);font-weight:700;cursor:pointer;margin-right:6px;">\${state.copied ? 'تم النسخ' : 'نسخ'}</button>
                </div>
              </div>
              <button type="button" class="btn btn-surface btn-sm" data-action="leave">خروج</button>
            </div>

            <div class="card">
              <h2 class="m3-h2">اللاعبون المتصلون (\${rm.players.filter((p) => p.connected).length})</h2>
              \${rm.players.map((p) => \`
                <div class="sub-row">
                  <strong style="font-size:14px;">\${esc(p.name)}\${p.id === state.myPlayerId ? ' (أنت)' : ''}</strong>
                  <span style="font-size:12px;font-weight:700;color:\${p.isHost ? 'var(--amber)' : 'var(--teal)'};">\${p.isHost ? 'المضيف' : 'لاعب'}</span>
                </div>\`).join('')}
            </div>

            <div class="card">
              <h2 class="m3-h2">إعدادات الجولة والتصنيفات</h2>

              <div class="row">
                <span style="font-size:14px;">عدد الجولات: <strong class="mono" style="color:var(--amber);">\${rm.settings.totalRounds}</strong></span>
                \${isHost ? \`
                  <div class="row-start">
                    <button type="button" class="btn btn-surface btn-icon" data-rounds="-1">−</button>
                    <button type="button" class="btn btn-surface btn-icon" data-rounds="1">+</button>
                  </div>\` : ''}
              </div>

              <div class="row">
                <span style="font-size:14px;">مؤقت الجولة: <strong style="color:var(--teal);">\${timerLabel}</strong></span>
                \${isHost ? \`<button type="button" class="btn btn-surface btn-sm" data-action="cycle-timer">تغيير</button>\` : ''}
              </div>

              <div class="row">
                <span style="font-size:13px;">تفعيل ستوب بعد 10 ثوانٍ</span>
                \${isHost ? \`<button type="button" class="btn btn-sm \${rm.settings.allowStopAfterTenSeconds ? 'btn-teal' : 'btn-surface'}" data-action="toggle-ten">\${rm.settings.allowStopAfterTenSeconds ? 'مفعّل' : 'متوقف'}</button>\` : \`<span class="m3-muted">\${rm.settings.allowStopAfterTenSeconds ? 'مفعّل' : 'متوقف'}</span>\`}
              </div>

              <div class="divider"></div>
              <div class="m3-h3">التصنيفات (\${rm.settings.categories.length})</div>
              <div class="chips">
                \${rm.settings.categories.map((cat) => \`
                  <span class="chip">
                    \${esc(cat)}
                    \${isHost && rm.settings.categories.length > 2 ? \`<button type="button" class="chip-x" data-del-cat="\${esc(cat)}" aria-label="حذف \${esc(cat)}">×</button>\` : ''}
                  </span>\`).join('')}
              </div>

              \${isHost ? \`
                <div class="row" style="margin-top:4px;">
                  <input class="m3-input flex-1" type="text" value="\${esc(state.newCategory)}" placeholder="إضافة تصنيف (أكل، مهنة...)" maxlength="24" data-bind="newCategory" />
                  <button type="button" class="btn btn-amber btn-sm" style="min-height:48px;" data-action="add-cat">+</button>
                </div>
                \${remainingSuggestions.length ? \`
                  <div class="chips">
                    \${remainingSuggestions.map((s) => \`<button type="button" class="chip" data-add-sug="\${esc(s)}">+ \${esc(s)}</button>\`).join('')}
                  </div>\` : ''}
              \` : ''}
            </div>

            \${isHost
              ? \`<button type="button" class="btn btn-amber btn-full" data-action="start">ابدأ اللعبة</button>\`
              : \`<div class="card" style="text-align:center;color:var(--amber);font-weight:700;">في انتظار المضيف لبدء اللعبة...</div>\`}
          </div>\`;

        screenEl.querySelector('[data-action="leave"]')?.addEventListener('click', () => sendAction({ type: 'LEAVE_ROOM' }));
        screenEl.querySelector('[data-action="copy-code"]')?.addEventListener('click', () => {
          navigator.clipboard?.writeText(rm.roomCode).catch(() => {});
          state.copied = true; render();
          setTimeout(() => { state.copied = false; if (state.room?.phase === 'LOBBY') render(); }, 1500);
        });
        screenEl.querySelectorAll('[data-rounds]').forEach((b) => {
          b.addEventListener('click', () => sendAction({
            type: 'UPDATE_SETTINGS',
            settings: { totalRounds: rm.settings.totalRounds + Number(b.dataset.rounds) }
          }));
        });
        screenEl.querySelector('[data-action="cycle-timer"]')?.addEventListener('click', () => {
          const presets = [0, 45, 60, 90, 120];
          const next = presets[(presets.indexOf(rm.settings.roundTimerSeconds) + 1) % presets.length];
          sendAction({ type: 'UPDATE_SETTINGS', settings: { roundTimerSeconds: next } });
        });
        screenEl.querySelector('[data-action="toggle-ten"]')?.addEventListener('click', () => {
          sendAction({ type: 'UPDATE_SETTINGS', settings: { allowStopAfterTenSeconds: !rm.settings.allowStopAfterTenSeconds } });
        });
        screenEl.querySelectorAll('[data-del-cat]').forEach((b) => {
          b.addEventListener('click', () => {
            sendAction({ type: 'UPDATE_SETTINGS', settings: { categories: rm.settings.categories.filter((c) => c !== b.dataset.delCat) } });
          });
        });
        screenEl.querySelector('[data-bind="newCategory"]')?.addEventListener('input', (e) => { state.newCategory = e.target.value; });
        screenEl.querySelector('[data-action="add-cat"]')?.addEventListener('click', () => {
          const clean = state.newCategory.trim();
          if (clean && !rm.settings.categories.includes(clean)) {
            state.newCategory = '';
            sendAction({ type: 'UPDATE_SETTINGS', settings: { categories: [...rm.settings.categories, clean] } });
          }
        });
        screenEl.querySelectorAll('[data-add-sug]').forEach((b) => {
          b.addEventListener('click', () => {
            sendAction({ type: 'UPDATE_SETTINGS', settings: { categories: [...rm.settings.categories, b.dataset.addSug] } });
          });
        });
        screenEl.querySelector('[data-action="start"]')?.addEventListener('click', () => sendAction({ type: 'START_GAME' }));
      }

      function renderWheelOrCountdown() {
        const rm = state.room;
        const me = rm.players.find((p) => p.id === state.myPlayerId);
        const isHost = Boolean(me && me.isHost);

        if (rm.phase === 'COUNTDOWN') {
          screenEl.innerHTML = \`
            <div class="countdown-wrap">
              <div class="m3-muted" style="font-size:16px;font-weight:700;">حرف الجولة \${rm.currentRound}</div>
              <div class="countdown-letter">\${esc(rm.currentLetter || 'أ')}</div>
              <div class="countdown-num">\${rm.countdownSeconds}</div>
              <div class="m3-h2">استعد للكتابة...</div>
            </div>\`;
          return;
        }

        screenEl.innerHTML = \`
          <div class="pad" style="align-items:center;text-align:center;justify-content:center;flex:1;">
            <h1 class="m3-h2" style="font-size:24px;color:var(--amber);">الجولة \${rm.currentRound} من \${rm.settings.totalRounds}</h1>
            <p class="m3-muted">الحروف المتبقية: <strong class="mono" style="color:var(--teal);">\${28 - rm.usedLetters.length}</strong> من 28</p>

            \${buildWheelSvg(rm.usedLetters, state.wheelRevealedLetter, state.wheelRotation)}

            \${rm.usedLetters.length ? \`<p class="m3-muted" style="font-size:12px;">الحروف السابقة: \${esc(rm.usedLetters.join(' · '))}</p>\` : ''}

            <div style="width:100%;margin-top:8px;">
              \${rm.currentLetter
                ? \`<div class="card" data-role="wheel-status" style="color:var(--teal);font-weight:800;">\${state.wheelRevealedLetter ? 'حرف الجولة هو: ' + esc(state.wheelRevealedLetter) : 'جاري لف العجلة واختيار الحرف...'}</div>\`
                : isHost
                  ? \`<button type="button" class="btn btn-amber btn-full" data-action="spin">لف العجلة</button>\`
                  : \`<div class="card" style="color:var(--amber);font-weight:700;">في انتظار المضيف للف عجلة الحروف...</div>\`}
            </div>
          </div>\`;

        screenEl.querySelector('[data-action="spin"]')?.addEventListener('click', () => sendAction({ type: 'SPIN_WHEEL' }));
      }

      function renderPlaying() {
        const rm = state.room;
        const letter = rm.currentLetter || 'أ';
        const cats = rm.settings.categories;
        const filled = cats.filter((c) => String(state.localAnswers[c] || '').trim().length > 0).length;
        const others = rm.players.filter((p) => p.id !== state.myPlayerId && p.connected);

        screenEl.innerHTML = \`
          <div class="sticky-top">
            <div class="row">
              <div class="row-start">
                <div class="letter-tile">\${esc(letter)}</div>
                <div class="col">
                  <strong class="font-display" style="font-size:16px;">الجولة \${rm.currentRound} / \${rm.settings.totalRounds}</strong>
                  <span class="m3-muted" style="font-size:12px;color:var(--teal);" data-role="filled-count">المكتمل: \${filled} من \${cats.length}</span>
                </div>
              </div>
              <div class="mono" style="font-size:24px;font-weight:800;color:var(--amber);" data-role="timer-val">\${state.elapsed}ث</div>
            </div>
            \${others.length ? \`<div class="m3-muted" style="font-size:11px;margin-top:6px;" data-role="others-progress">\${others.map((p) => \`\${esc(p.name)} (\${p.filledCount}/\${cats.length})\`).join(' · ')}</div>\` : ''}
          </div>

          <div class="pad" style="flex:1;">
            \${cats.map((cat, idx) => {
              const val = state.localAnswers[cat] || '';
              const valid = val.trim() && startsOk(val, letter);
              const bad = val.trim() && !valid;
              return \`
                <div class="card" style="padding:12px;gap:6px;">
                  <div class="row">
                    <label class="m3-h3" for="ans-\${opts.id}-\${idx}">\${esc(cat)}</label>
                    <span data-hint="\${idx}" style="font-size:12px;font-weight:700;color:\${bad ? 'var(--crimson)' : valid ? 'var(--teal)' : 'transparent'};">\${bad ? 'يجب أن تبدأ بـ ' + letter : valid ? '✓ صحيح' : '.'}</span>
                  </div>
                  <input id="ans-\${opts.id}-\${idx}" class="m3-input \${bad ? 'err' : valid ? 'ok' : ''}" type="text" value="\${esc(val)}" placeholder="كلمة تبدأ بحرف \${esc(letter)}..." autocomplete="off" \${state.inputsLocked ? 'disabled' : ''} data-cat="\${esc(cat)}" data-idx="\${idx}" />
                </div>\`;
            }).join('')}
          </div>

          <div class="sticky-bottom">
            <button type="button" class="btn btn-full btn-surface" data-role="stop-btn" disabled>املأ الخانات لتفعيل ستوب!</button>
          </div>\`;

        const inputs = Array.from(screenEl.querySelectorAll('input[data-cat]'));
        inputs.forEach((inp, idx) => {
          inp.addEventListener('input', (e) => {
            const cat = inp.dataset.cat;
            const val = e.target.value;
            state.localAnswers[cat] = val;
            const valid = val.trim() && startsOk(val, letter);
            const bad = val.trim() && !valid;
            inp.className = 'm3-input ' + (bad ? 'err' : valid ? 'ok' : '');
            const hint = screenEl.querySelector(\`[data-hint="\${idx}"]\`);
            if (hint) {
              hint.style.color = bad ? 'var(--crimson)' : valid ? 'var(--teal)' : 'transparent';
              hint.textContent = bad ? 'يجب أن تبدأ بـ ' + letter : valid ? '✓ صحيح' : '.';
            }
            const fCount = cats.filter((c) => String(state.localAnswers[c] || '').trim().length > 0).length;
            const fcEl = screenEl.querySelector('[data-role="filled-count"]');
            if (fcEl) fcEl.textContent = \`المكتمل: \${fCount} من \${cats.length}\`;
            updateActiveTimerAndStopBtn();
            sendAction({ type: 'UPDATE_DRAFT', answers: state.localAnswers });
          });
          inp.addEventListener('keydown', (e) => {
            if (e.key === 'Enter') {
              e.preventDefault();
              if (inputs[idx + 1]) inputs[idx + 1].focus();
              else screenEl.querySelector('[data-role="stop-btn"]')?.click();
            }
          });
        });

        screenEl.querySelector('[data-role="stop-btn"]')?.addEventListener('click', () => {
          if (state.inputsLocked) return;
          state.inputsLocked = true;
          sendAction({ type: 'TRIGGER_STOP', answers: state.localAnswers });
          updateActiveTimerAndStopBtn();
        });

        updateActiveTimerAndStopBtn();
      }

      function renderReview() {
        const rm = state.room;
        const rev = rm.review;
        if (!rev) return;
        const me = rm.players.find((p) => p.id === state.myPlayerId);
        const isHost = Boolean(me && me.isHost);
        const cats = rm.settings.categories;
        const visible = state.reviewFilter === 'ALL' ? cats : cats.filter((c) => c === state.reviewFilter);

        const statusInfo = (st) => {
          if (st === 'UNIQUE') return ['إجابة فريدة · +10', 'var(--teal)'];
          if (st === 'DUPLICATE') return ['مكررة · +5', 'var(--amber)'];
          if (st === 'WRONG_LETTER') return ['حرف خاطئ · 0', 'var(--crimson)'];
          if (st === 'REJECTED') return ['مرفوضة بالتصويت · 0', 'var(--crimson)'];
          return ['فارغة · 0', 'var(--muted)'];
        };

        screenEl.innerHTML = \`
          <div class="sticky-top">
            <h1 class="m3-h2" style="color:var(--amber);">مراجعة الجولة \${rev.roundNumber} — حرف (\${esc(rev.letter)})</h1>
            <p class="m3-muted" style="font-size:12px;margin-top:2px;">أوقف الجولة: <strong style="color:var(--text);">\${esc(rev.stoppedByPlayerName)}</strong></p>
            <div style="font-size:13px;font-weight:700;color:var(--teal);margin-top:6px;">
              \${rm.players.map((p) => \`\${esc(p.name)}: <span class="mono">+\${rev.roundPointsByPlayer[p.id] || 0}</span>\`).join(' · ')}
            </div>
            <div class="scroll-row" style="margin-top:9px;">
              <button type="button" class="chip \${state.reviewFilter === 'ALL' ? 'active' : ''}" data-filter="ALL">الكل (\${cats.length})</button>
              \${cats.map((c) => \`<button type="button" class="chip \${state.reviewFilter === c ? 'active' : ''}" data-filter="\${esc(c)}">\${esc(c)}</button>\`).join('')}
            </div>
          </div>

          <div class="pad" style="flex:1;">
            \${visible.map((cat) => \`
              <div class="card">
                <h2 class="m3-h2" style="color:var(--teal);">\${esc(cat)}</h2>
                \${(rev.byCategory[cat] || []).map((d) => {
                  const [label, col] = statusInfo(d.status);
                  const canVote = d.rawAnswer && d.status !== 'WRONG_LETTER';
                  return \`
                    <div class="sub-row \${d.isRejected ? 'rejected' : ''}">
                      <div class="col flex-1">
                        <span class="m3-muted" style="font-size:12px;">\${esc(d.playerName)}</span>
                        <strong class="font-display \${d.isRejected ? 'line-through' : ''}" style="font-size:15px;">\${esc(d.rawAnswer || '— بدون إجابة —')}</strong>
                        <span style="font-size:12px;font-weight:700;color:\${col};">\${label}</span>
                      </div>
                      \${canVote
                        ? \`<button type="button" class="btn btn-sm \${d.isRejected ? 'btn-teal' : 'btn-surface'}" style="\${d.isRejected ? '' : 'color:#FCA5A5;'}" data-vote-cat="\${esc(cat)}" data-vote-pid="\${esc(d.playerId)}">\${d.isRejected ? 'قبول' : 'رفض'}</button>\`
                        : \`<span class="mono" style="font-weight:800;color:var(--muted);padding:0 8px;">0</span>\`}
                    </div>\`;
                }).join('')}
              </div>\`).join('')}
          </div>

          <div class="sticky-bottom">
            \${isHost
              ? \`<button type="button" class="btn btn-amber btn-full" data-action="finalize">اعتماد النقاط والانتقال للترتيب</button>\`
              : \`<div style="text-align:center;color:var(--amber);font-weight:700;font-size:13px;padding:8px 0;">يمكنك التصويت الآن — بانتظار المضيف لاعتماد النقاط...</div>\`}
          </div>\`;

        screenEl.querySelectorAll('[data-filter]').forEach((b) => {
          b.addEventListener('click', () => { state.reviewFilter = b.dataset.filter; render(); });
        });
        screenEl.querySelectorAll('[data-vote-cat]').forEach((b) => {
          b.addEventListener('click', () => sendAction({
            type: 'TOGGLE_DISPUTE',
            category: b.dataset.voteCat,
            targetPlayerId: b.dataset.votePid
          }));
        });
        screenEl.querySelector('[data-action="finalize"]')?.addEventListener('click', () => sendAction({ type: 'FINALIZE_REVIEW' }));
      }

      function startConfetti(canvas) {
        if (!canvas) return;
        const ctx = canvas.getContext('2d');
        if (!ctx) return;
        const rect = canvas.getBoundingClientRect();
        const dpr = Math.min(window.devicePixelRatio || 1, 2);
        const w = Math.max(280, rect.width || 380);
        const h = Math.max(480, rect.height || 700);
        canvas.width = w * dpr;
        canvas.height = h * dpr;
        ctx.scale(dpr, dpr);

        const colors = ['#F59E0B', '#14B8A6', '#EF4444', '#FDE68A', '#38BDF8', '#F472B6', '#F5EFE6'];
        const pieces = Array.from({ length: 70 }, () => ({
          x: Math.random() * w,
          y: -Math.random() * h,
          vx: (Math.random() - 0.5) * 1.4,
          vy: 1.8 + Math.random() * 2.8,
          w: 6 + Math.random() * 7,
          h: 10 + Math.random() * 10,
          rot: Math.random() * Math.PI * 2,
          vrot: (Math.random() - 0.5) * 0.16,
          color: colors[Math.floor(Math.random() * colors.length)],
        }));

        function step() {
          ctx.clearRect(0, 0, w, h);
          for (const p of pieces) {
            p.x += p.vx + Math.sin(p.y * 0.025) * 0.6;
            p.y += p.vy;
            p.rot += p.vrot;
            if (p.y > h + 20) {
              p.y = -20;
              p.x = Math.random() * w;
            }
            ctx.save();
            ctx.translate(p.x, p.y);
            ctx.rotate(p.rot);
            ctx.fillStyle = p.color;
            ctx.globalAlpha = 0.9;
            ctx.fillRect(-p.w / 2, -p.h / 2, p.w, p.h);
            ctx.restore();
          }
          confettiRaf = requestAnimationFrame(step);
        }
        confettiRaf = requestAnimationFrame(step);
      }

      function renderLeaderboard() {
        const rm = state.room;
        const me = rm.players.find((p) => p.id === state.myPlayerId);
        const isHost = Boolean(me && me.isHost);
        const over = rm.phase === 'GAME_OVER';
        const sorted = [...rm.players].sort((a, b) => b.totalScore - a.totalScore);

        if (over && state.showCelebration) {
          const topScore = sorted[0]?.totalScore || 0;
          const winners = sorted.filter((p) => p.totalScore === topScore);
          const isTie = winners.length > 1;
          const winnerNames = winners.map((p) => p.name).join(' و ') || 'البطل';

          screenEl.innerHTML = \`
            <div class="celebration-wrap">
              <canvas class="confetti-canvas" data-role="confetti"></canvas>
              <div class="celebration-content">
                <div class="trophy-icon">🏆</div>
                <div class="m3-h2" style="color:var(--teal);font-size:20px;">\${isTie ? '🎉 تعادل في الصدارة! 🎉' : '🎉 مبروك للفائز! 🎉'}</div>
                <div class="winner-card">
                  <span class="m3-muted" style="font-size:14px;font-weight:700;">\${isTie ? 'أبطال أتوبيس كومبليت' : 'الفائز هو'}</span>
                  <div class="winner-name">\${esc(winnerNames)}</div>
                  <div class="divider" style="width:100%;"></div>
                  <div class="winner-score"><span class="mono" style="color:var(--amber);">\${topScore}</span> نقطة</div>
                  <span style="font-size:13px;color:var(--teal);font-weight:700;">بعد \${rm.settings.totalRounds} جولات حماسية</span>
                </div>
              </div>
              <div style="position:relative;z-index:2;width:100%;margin-top:16px;">
                <button type="button" class="btn btn-amber btn-full" data-action="to-scores">عرض نقاط كل اللاعبين</button>
              </div>
            </div>\`;

          startConfetti(screenEl.querySelector('[data-role="confetti"]'));
          screenEl.querySelector('[data-action="to-scores"]')?.addEventListener('click', () => {
            state.showCelebration = false;
            render();
          });
          return;
        }

        screenEl.innerHTML = \`
          <div class="pad" style="flex:1;">
            <div class="row">
              <div class="col flex-1">
                <h1 class="m3-title">\${over ? 'النتائج النهائية' : 'ترتيب الجولة ' + rm.currentRound}</h1>
                <p class="m3-h3" style="color:var(--teal);">\${over && sorted[0] ? 'مبروك للفائز ' + esc(sorted[0].name) + '!' : 'الجولة ' + rm.currentRound + ' من ' + rm.settings.totalRounds}</p>
              </div>
              \${over ? \`<button type="button" class="btn btn-surface btn-sm" data-action="replay-party">الاحتفال 🎉</button>\` : ''}
            </div>

            <div class="col" style="gap:10px;flex:1;margin-top:6px;">
              \${sorted.map((p, i) => \`
                <div class="card" style="\${i === 0 ? 'border-color:var(--amber);background:rgba(245,158,11,0.12);' : ''}">
                  <div class="row">
                    <div class="row-start">
                      <span class="mono" style="font-size:22px;font-weight:900;color:\${i === 0 ? 'var(--amber)' : 'var(--muted)'};">#\${i + 1}</span>
                      <div class="col">
                        <strong class="font-display" style="font-size:17px;">\${esc(p.name)}\${p.id === state.myPlayerId ? ' (أنت)' : ''}</strong>
                        <span style="font-size:12px;color:var(--teal);">نقاط الجولة: <span class="mono">+\${p.lastRoundScore}</span></span>
                      </div>
                    </div>
                    <span class="mono" style="font-size:26px;font-weight:900;color:var(--amber);">\${p.totalScore}</span>
                  </div>
                </div>\`).join('')}
            </div>

            \${isHost
              ? \`<button type="button" class="btn btn-amber btn-full" data-action="\${over ? 'reset' : 'next'}">\${over ? 'لعبة جديدة' : 'الجولة التالية'}</button>\`
              : \`<div class="card" style="text-align:center;color:var(--muted);font-weight:700;">\${over ? 'في انتظار المضيف لبدء لعبة جديدة...' : 'في انتظار المضيف لبدء الجولة التالية...'}</div>\`}
          </div>\`;

        screenEl.querySelector('[data-action="replay-party"]')?.addEventListener('click', () => {
          state.showCelebration = true;
          if (opts.playAudio) AudioFX.fanfare();
          render();
        });
        screenEl.querySelector('[data-action="next"]')?.addEventListener('click', () => sendAction({ type: 'NEXT_ROUND' }));
        screenEl.querySelector('[data-action="reset"]')?.addEventListener('click', () => sendAction({ type: 'RESET_GAME' }));
      }

      connectSSE();

      return {
        destroy() {
          clearInterval(elapsedTimer);
          clearTimeout(revealTimer);
          stopWheelAnim();
          stopConfetti();
          es?.close();
          frame.remove();
        }
      };
    }

    const stage = document.getElementById('stage');
    const btnSingle = document.getElementById('btn-single');
    const btnDual = document.getElementById('btn-dual');
    let activeDevices = [];

    function mountMode(dual) {
      activeDevices.forEach((d) => d.destroy());
      activeDevices = [];
      btnSingle.classList.toggle('active', !dual);
      btnDual.classList.toggle('active', dual);

      if (dual) {
        activeDevices.push(createAndroidDevice(stage, { id: 'host', label: 'Android — المضيف (Host)', defaultTab: 'host', defaultName: 'أحمد', playAudio: true }));
        activeDevices.push(createAndroidDevice(stage, { id: 'client', label: 'Android — صديق (Client)', defaultTab: 'join', defaultName: 'سارة', playAudio: false }));
      } else {
        activeDevices.push(createAndroidDevice(stage, { id: 'main', label: 'Android · أتوبيس كومبليت', defaultTab: 'host', defaultName: '', playAudio: true }));
      }
    }

    btnSingle.addEventListener('click', () => mountMode(false));
    btnDual.addEventListener('click', () => mountMode(true));
    mountMode(false);
  </script>
</body>
</html>`;

// ============================================================================
// HTTP SERVER ON PORT 3000
// ============================================================================

const server = http.createServer((req, res) => {
  const url = new URL(req.url || '/', `http://localhost:${PORT}`);

  if (req.method === 'GET' && url.pathname === '/health') {
    res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' });
    res.end(JSON.stringify({ status: 'ok', hostIp: HOST_IP, activeRooms: rooms.size }));
    return;
  }

  if (req.method === 'GET' && url.pathname === '/api/stream') {
    const clientId = crypto.randomUUID().slice(0, 8);
    res.writeHead(200, {
      'Content-Type': 'text/event-stream; charset=utf-8',
      'Cache-Control': 'no-cache, no-transform',
      Connection: 'keep-alive',
    });
    sseClients.set(clientId, res);
    sendSse(clientId, {
      type: 'CONNECTED',
      clientId,
      hostIp: HOST_IP,
      rooms: getDiscoveredRooms(),
    });

    const heartbeat = setInterval(() => {
      if (!res.writableEnded) res.write(': ping\n\n');
    }, 20000);

    req.on('close', () => {
      clearInterval(heartbeat);
      sseClients.delete(clientId);
      leaveRoom(clientId, true);
    });
    return;
  }

  if (req.method === 'POST' && url.pathname === '/api/action') {
    let raw = '';
    req.on('data', (chunk) => {
      raw += chunk;
      if (raw.length > 65536) req.destroy();
    });
    req.on('end', () => {
      let body = {};
      try {
        body = JSON.parse(raw || '{}');
      } catch {
        res.writeHead(400, { 'Content-Type': 'application/json; charset=utf-8' });
        res.end(JSON.stringify({ ok: false, error: 'صيغة غير صالحة' }));
        return;
      }
      const result = handleAction(body.clientId, body);
      res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' });
      res.end(JSON.stringify(result));
    });
    return;
  }

  res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' });
  res.end(ANDROID_PREVIEW_HTML);
});

server.listen(PORT, '0.0.0.0', () => {
  console.log(`Autobus Complete Android preview running on http://0.0.0.0:${PORT} (LAN IP: ${HOST_IP})`);
});
