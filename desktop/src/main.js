'use strict';
// Nebula for Windows — main process.
// Owns the windows (island, glow, settings, hidden mic), the hotkey, the tray,
// the "Hey Nebula" wake word, and the listen → think → speak flow.

const {
  app, BrowserWindow, Tray, Menu, ipcMain, globalShortcut, screen, nativeImage, safeStorage, Notification, shell, nativeTheme,
  utilityProcess, MessageChannelMain, powerMonitor, desktopCapturer, dialog,
} = require('electron');
const fs = require('fs');
const path = require('path');
const { Brain, cleanKey } = require('./brain');
const { wakeThreshold } = require('./voice');
const interrupt = require('./interrupt');
const { Widgets } = require('./widgets');
const { WinHelper, NOT_GAMES, isGamePath } = require('./win32');
const os = require('os');
const net = require('net');
const { execFile, spawn } = require('child_process');
const { Store } = require('./store');
const { Agent, TOOLS: AGENT_TOOLS, step: agentStep, toolMsg: agentToolMsg } = require('./agent');
const { Workspace } = require('./workspace');
const { CallSession } = require('./call');
const { MeetingSession } = require('./meeting');

// Never interrupt the user with crash dialogs: log quietly and keep running.
const LOG = () => path.join(app.getPath('userData'), 'nebula.log');
const support = require('./support');
const { Beam, lanAddress } = require('./beam');
const { MoodPlay, pagePath: moodPagePath } = require('./moodplay');
function log(...a) {
  try { if (a.some((x) => x instanceof Error) || /error|fail/i.test(String(a[0]))) support.note(a.map((x) => (x instanceof Error ? x.message : String(x))).join(' ')); } catch { /* */ }
  try {
    const line = `[${new Date().toISOString()}] ${a.map((x) => (x instanceof Error ? x.stack : typeof x === 'string' ? x : JSON.stringify(x))).join(' ')}\n`;
    const f = LOG(); if (fs.existsSync(f) && fs.statSync(f).size > 512 * 1024) fs.renameSync(f, f + '.old');
    fs.appendFileSync(f, line);
  } catch { /* */ }
}
process.on('uncaughtException', (e) => log('uncaught', e));
process.on('unhandledRejection', (e) => log('unhandled', e));

if (!app.requestSingleInstanceLock()) { app.quit(); }
app.setAppUserModelId('com.nebula.desktop');

// ------------------------------------------------------------------ config

const CONFIG_PATH = () => path.join(app.getPath('userData'), 'config.json');
const DEFAULTS = {
  wakeEnabled: true,
  sensitivity: 0.5,
  intensity: 0.75,
  hotkey: 'Alt+Space',
  speak: true,
  followUps: true,       // keep listening briefly after Nebula answers
  widgets: [],           // desktop widgets switched on: voice, music, ask, tasks, sports, daily
  widgetPos: {},         // where you left each one
  widgetsOnTop: false,   // keep widgets above other windows (off: they sit on the desktop like any window)
  interruptOn: true,     // Voice Interrupt: talk over Nebula and it stops and listens
  interruptSens: 0.5,    // 0 = only clear, loud speech; 1 = picks up softer voices (more false stops on speakers)
  interruptAck: true,    // answer an interruption with a short natural "Got you —"
  performance: 'auto',   // 'auto' (lite on battery) | 'full' | 'lite'
  voice: '',
  startWithWindows: true,
  islandMode: 'always', // 'always' | 'active'
  model: '',
  noSearchModel: '',
  geminiKeyEnc: '',
  voiceEngine: 'eleven', // 'eleven' (ElevenLabs, the default) | 'gemini' (Gemini's natural voice) | 'system' (Windows voice)
  elevenKeyEnc: '',
  groqKeyEnc: '',
  elevenVoice: '21m00Tcm4TdlvDq8ikWAM',
  elevenVoiceName: 'Rachel',
  elevenFast: false,
  geminiVoice: 'Charon',
  islandScale: 1,        // 0.7 – 1.5
  islandX: 0,            // px from centre
  islandY: 0,            // px down from the top
  r3cket: true,          // game mode
  r3cketQuiet: true,     // hide the resting island while gaming
  clickInterval: 100,    // ms between auto-clicks
  clickHotkey: 'Ctrl+Alt+K',
  games: [],             // extra .exe names that count as games
  r3cketHud: true,       // game time, ping, CPU and RAM in the island while you play
  r3cketPower: true,     // High performance power plan + game priority while playing
  crosshairHotkey: 'Ctrl+Alt+X',
  userName: '', nameSayAs: '', nameHeardAs: [],
  screenShare: false,
  theme: 'system',       // 'system' | 'light' | 'dark'
  currency: '',
  islandMusic: true,     // what's playing (Spotify, YouTube, any app using Windows' media controls), themed by its album art
  sportsOn: true,        // live scores in the island while your teams play
  sportsGoals: true,     // the goal animation + cheer
  sportsEvents: true,    // cards (with rugby timers), substitution boards and scorers
  skipUpdate: '',        // a version the user chose to skip
  beamVisible: true,     // nearby Nebula devices can find this PC (every Beam still has to be accepted here)
  beamMaxMb: 2048,       // largest Beam this PC accepts
  sportsTeams: [],       // [{league, id, abbr, name, color}]
};
let configData = { ...DEFAULTS };
const config = {
  get: (k) => configData[k],
  set: (k, v) => { configData[k] = v; saveConfig(); },
};
function loadConfig() {
  try { configData = { ...DEFAULTS, ...JSON.parse(fs.readFileSync(CONFIG_PATH(), 'utf8')) }; } catch { /* first run */ }
  // Groq is gone: Nebula runs on Gemini. Forget any Groq keys and Orpheus settings this PC still holds.
  if ('groqKeyEnc' in configData || 'groqExtraEnc' in configData || configData.voiceEngine === 'groq') {
    for (const k of ['groqKeyEnc', 'groqExtraEnc', 'activeKey', 'groqVoice', 'voiceModel']) delete configData[k];
    if (configData.voiceEngine === 'groq') configData.voiceEngine = 'eleven';
    configData.model = ''; configData.noSearchModel = '';
    saveConfig();
  }
}
function saveConfig() {
  try { fs.mkdirSync(path.dirname(CONFIG_PATH()), { recursive: true }); fs.writeFileSync(CONFIG_PATH(), JSON.stringify(configData, null, 2)); } catch { /* ignore */ }
}
function decrypt(enc) {
  if (!enc) return '';
  try {
    return safeStorage.isEncryptionAvailable()
      ? safeStorage.decryptString(Buffer.from(enc, 'base64'))
      : Buffer.from(enc, 'base64').toString('utf8');
  } catch { return ''; }
}
function encrypt(key) {
  const buf = safeStorage.isEncryptionAvailable() ? safeStorage.encryptString(key) : Buffer.from(key, 'utf8');
  return key ? buf.toString('base64') : '';
}
function getKey() { const k = decrypt(configData.geminiKeyEnc); return k.length >= 20 ? k : ''; }
function getElevenKey() { const k = decrypt(configData.elevenKeyEnc); return k.length >= 20 ? k : ''; }
/** Groq: text-only backup brain (understanding, documents) if Gemini can't answer. Never a voice. */
function getGroqKey() { const k = decrypt(configData.groqKeyEnc); return k.length >= 20 ? k : ''; }
function setKey(raw) {
  const key = cleanKey(raw);
  configData.geminiKeyEnc = key ? encrypt(key) : '';
  configData.noSearchModel = '';
  saveConfig();
}

// ------------------------------------------------------------------ windows

let island; let glow; let ear; let settings; let tray;
const ISLAND_W = 780;
const ISLAND_H = 520;
const asset = (f) => path.join(__dirname, f);
const iconPath = () => asset('icon.png');

const baseWebPrefs = {
  preload: asset('preload.js'),
  contextIsolation: true,
  nodeIntegration: false,
  backgroundThrottling: false,
};

function primaryBounds() { return screen.getPrimaryDisplay().bounds; }
const clamp = (v, a, b) => Math.min(b, Math.max(a, Number(v) || 0));
function islandBounds() {
  const b = primaryBounds();
  const k = clamp(configData.islandScale || 1, 0.7, 1.5);
  const w = Math.round(ISLAND_W * k), h = Math.round(ISLAND_H * k);
  const x = Math.round(b.x + (b.width - w) / 2 + clamp(configData.islandX, -600, 600));
  return { x: clamp(x, b.x, b.x + b.width - w), y: b.y + Math.round(clamp(configData.islandY, 0, 80)), width: w, height: h };
}

function createIsland() {
  island = new BrowserWindow({
    ...islandBounds(),
    transparent: true, frame: false, resizable: false, movable: false, hasShadow: false,
    skipTaskbar: true, alwaysOnTop: true, show: false, fullscreenable: false, focusable: true,
    backgroundColor: '#00000000', webPreferences: baseWebPrefs,
  });
  island.setAlwaysOnTop(true, 'screen-saver');
  island.setVisibleOnAllWorkspaces(true);
  island.setIgnoreMouseEvents(true, { forward: true });
  island.loadFile(asset('island.html'));
  island.webContents.on('did-finish-load', () => island.webContents.setZoomFactor(clamp(configData.islandScale || 1, 0.7, 1.5)));
  island.once('ready-to-show', () => {
    if (configData.islandMode === 'always') island.showInactive();
    pushIslandState();
  });
}

function createGlow() {
  const b = primaryBounds();
  glow = new BrowserWindow({
    x: b.x, y: b.y, width: b.width, height: b.height,
    transparent: true, frame: false, resizable: false, movable: false, hasShadow: false,
    skipTaskbar: true, alwaysOnTop: true, show: false, focusable: false, fullscreenable: false,
    backgroundColor: '#00000000', webPreferences: baseWebPrefs,
  });
  glow.setAlwaysOnTop(true, 'screen-saver');
  glow.setVisibleOnAllWorkspaces(true);
  glow.setIgnoreMouseEvents(true);
  glow.loadFile(asset('glow.html'));
}

/**
 * Lite mode (automatic on battery, or chosen in Settings): no full-screen glow window at all —
 * the island's own rim does the job. Much lighter on laptops.
 */
function liteMode() {
  const p = configData.performance || 'auto';
  return p === 'lite' || (p === 'auto' && (powerMonitor.isOnBatteryPower() || weakPc()));
}
/** Laptops without GPU compositing, or with few cores and little memory, get the light visuals automatically. */
let weak = null;
function weakPc() {
  if (weak != null) return weak;
  let gpu = '';
  try { gpu = String(app.getGPUFeatureStatus().gpu_compositing || ''); } catch { /* */ }
  weak = /disabled|unavailable|software/.test(gpu) || (os.cpus().length <= 4 && os.totalmem() < 8.5 * 1024 ** 3);
  log('perf', `gpu_compositing=${gpu} cores=${os.cpus().length} mem=${Math.round(os.totalmem() / 1024 ** 3)}GB → ${weak ? 'lite' : 'full'}`);
  return weak;
}
let glowKill = null;
/** The glow window only exists while it's needed (frees the graphics chip the rest of the time). */
function showGlow(msg) {
  if (liteMode()) return;
  clearTimeout(glowKill);
  if (!glow || glow.isDestroyed()) {
    createGlow();
    glow.webContents.once('did-finish-load', () => { pushIslandState(); if (msg) send(glow, msg); if (glow && !glow.isDestroyed()) glow.showInactive(); });
    return;
  }
  if (msg) send(glow, msg);
  glow.showInactive();
}
function dropGlow(afterMs) {
  clearTimeout(glowKill);
  glowKill = setTimeout(() => {
    if (session.active) return;
    if (glow && !glow.isDestroyed()) glow.destroy();
    glow = null;
  }, afterMs);
}

function createEar() {
  ear = new BrowserWindow({ show: false, width: 200, height: 200, webPreferences: baseWebPrefs });
  ear.loadFile(asset('ear.html'));
}

/** The Nebula app window (Chat · Tasks · Files · Settings), in the phone app's design. */
function openApp(view) {
  if (Date.now() - lastUpdateCheck > 10 * 60000) updateCheck();
  if (settings && !settings.isDestroyed()) {
    if (settings.isMinimized()) settings.restore();
    settings.show(); settings.focus();
    if (view) send(settings, 'app:open', view);
    return;
  }
  const dark = configData.theme === 'dark' || (configData.theme !== 'light' && nativeTheme.shouldUseDarkColors);
  settings = new BrowserWindow({
    width: 1180, height: 780, minWidth: 860, minHeight: 580, title: 'Nebula',
    backgroundColor: dark ? '#121110' : '#E7E5E2', icon: iconPath(), show: false,
    titleBarStyle: 'hidden',
    titleBarOverlay: { color: '#00000000', symbolColor: dark ? '#F3EFEA' : '#262422', height: 46 },
    webPreferences: { ...baseWebPrefs, backgroundThrottling: true }, // the app window may sleep when hidden
  });
  settings.loadFile(asset('app.html'), view ? { query: { view } } : undefined);
  settings.once('ready-to-show', () => settings.show());
  settings.webContents.setWindowOpenHandler(({ url }) => { if (/^https?:/.test(url)) shell.openExternal(url); return { action: 'deny' }; });
}
const openSettings = () => openApp('settings');

function repositionWindows() {
  const b = primaryBounds();
  if (island) { island.setBounds(islandBounds()); island.webContents.setZoomFactor(clamp(configData.islandScale || 1, 0.7, 1.5)); }
  if (glow && !glow.isDestroyed()) glow.setBounds({ x: b.x, y: b.y, width: b.width, height: b.height });
}

function send(win, channel, data) {
  if (win && !win.isDestroyed()) win.webContents.send(channel, data);
}

// ------------------------------------------------------------------ tray + hotkeys

function createTray() {
  let img = nativeImage.createFromPath(iconPath());
  if (!img.isEmpty()) img = img.resize({ width: 16, height: 16 });
  tray = new Tray(img);
  tray.setToolTip('Nebula');
  tray.on('click', () => toggleSession('tray'));
  refreshTrayMenu();
}

function refreshTrayMenu() {
  if (!tray) return;
  tray.setContextMenu(Menu.buildFromTemplate([
    { label: 'Open Nebula', click: () => openApp() },
    { label: 'Open Nebula Workspace', click: () => openWorkspace() },
    { label: `Talk to Nebula   (${configData.hotkey})`, click: () => startSession('tray') },
    { type: 'separator' },
    {
      label: 'Listen for “Hey Nebula”', type: 'checkbox', checked: configData.wakeEnabled,
      click: (i) => { config.set('wakeEnabled', i.checked); updateEar(); broadcastSettings(); },
    },
    {
      label: 'Always show the island', type: 'checkbox', checked: configData.islandMode === 'always',
      click: (i) => { config.set('islandMode', i.checked ? 'always' : 'active'); applyIslandMode(); broadcastSettings(); },
    },
    { label: 'Settings…', click: openSettings },
    { type: 'separator' },
    { label: 'Quit Nebula', click: () => { app.isQuitting = true; app.quit(); } },
  ]));
}

let registeredHotkey = null;
function registerHotkeys() {
  globalShortcut.unregisterAll();
  registeredHotkey = null;
  const wanted = configData.hotkey || DEFAULTS.hotkey;
  try { if (globalShortcut.register(wanted, () => toggleSession('hotkey'))) registeredHotkey = wanted; } catch { /* invalid */ }
  if (!registeredHotkey && wanted !== 'Ctrl+Alt+N') {
    try { if (globalShortcut.register('Ctrl+Alt+N', () => toggleSession('hotkey'))) registeredHotkey = 'Ctrl+Alt+N'; } catch { /* */ }
  }
  try { if (configData.crosshairHotkey) globalShortcut.register(configData.crosshairHotkey, () => showCrosshair(!(cross && !cross.isDestroyed()))); } catch { /* invalid */ }
  // R3cket auto-clicker on/off.
  try { if (configData.clickHotkey) globalShortcut.register(configData.clickHotkey, () => clicker(clickerState.running ? 'stop' : 'start')); } catch { /* invalid */ }
  // The Copilot key on newer keyboards sends Win+Shift+F23.
  try { globalShortcut.register('Super+Shift+F23', () => toggleSession('copilot')); } catch { /* not supported */ }
  refreshTrayMenu();
}

function applyIslandMode() {
  if (!island) return;
  if (configData.sportsOn && sportsGames.length && !(r3.gaming && configData.r3cketQuiet)) { island.showInactive(); return; }
  if (configData.islandMusic !== false && nowPlaying && nowPlaying.playing && !(r3.gaming && configData.r3cketQuiet)) { island.showInactive(); return; }
  const quiet = r3.gaming && configData.r3cketQuiet && !clickerState.running && !configData.r3cketHud;
  if (session.active || (configData.islandMode === 'always' && !quiet) || clickerState.running) island.showInactive();
  else island.hide();
}

function applyLoginItem() {
  try { app.setLoginItemSettings({ openAtLogin: !!configData.startWithWindows, args: ['--hidden'] }); } catch { /* */ }
}

// ------------------------------------------------------------------ wake word + mic

// Listening runs in a separate background process (ears.js) so the wake word never stalls the PC.
let ears = null;
let wake = false;       // wake word loaded and listening
let wakeError = '';
function modelDir() {
  return app.isPackaged ? path.join(process.resourcesPath, 'kws') : path.join(__dirname, '..', 'models', 'kws');
}
function startEars() {
  if (ears) return;
  ears = utilityProcess.fork(path.join(__dirname, 'ears.js'), [], { serviceName: 'Nebula listening' });
  ears.on('message', onEars);
  ears.on('exit', (code) => {
    ears = null; wake = false;
    log('ears stopped', code);
    if (!quitting) setTimeout(() => { startEars(); initWake(); connectEarPort(); }, 2000); // restart quietly
  });
  connectEarPort();
}
/** A direct pipe from the mic window to the listening process (audio never passes through here). */
function connectEarPort() {
  if (!ears || !ear || ear.isDestroyed()) return;
  const { port1, port2 } = new MessageChannelMain();
  ears.postMessage({ type: 'port' }, [port2]);
  ear.webContents.postMessage('ear:port', null, [port1]);
}
function onEars(m) {
  if (m.type === 'ready') { wake = !!m.wake; wakeError = ''; broadcastSettings(); pushIslandState(); }
  else if (m.type === 'error') { wakeError = m.message; log(m.message); if (/Wake word/.test(m.message)) { wake = false; broadcastSettings(); } }
  else if (m.type === 'wake') { if (!session.active && !callSession && !meetSession) startSession('wake'); } // no "Hey Nebula" during a bot call
  else if (m.type === 'level') { if (session.active) { send(island, 'island:level', m.level); if (glow && !glow.isDestroyed() && glow.isVisible()) send(glow, 'vibrance:level', m.level); } }
  else if (m.type === 'barge') {
    // Voice Interrupt: you started talking over Nebula. Stop the voice at once (nothing more is spoken) and listen.
    if (m.token !== session.token || session.phase !== 'speaking') return;
    session.speechId++; session.barged = true; session.cutOn = session.reply;
    send(island, 'island:speak-stop');
    session.listening = m.token;
    setPhase('listening');
  }
  else if (m.type === 'utterance') {
    if (m.token !== session.token || session.listening !== m.token) return;
    session.listening = 0;
    onUtterance(m.wav ? Buffer.from(m.wav) : null, m.token);
  }
}
function initWake() {
  if (!ears) startEars();
  ears.postMessage({ type: 'config', modelDir: modelDir(), threshold: wakeThreshold(configData.sensitivity), wake: !!configData.wakeEnabled });
}

let earRunning = false;
let quitting = false;
function updateEar() {
  const shouldRun = configData.wakeEnabled || session.active;
  if (shouldRun !== earRunning) {
    earRunning = shouldRun;
    send(ear, shouldRun ? 'ear:start' : 'ear:stop');
  }
}

/** Fallback path if the direct mic pipe isn't available. */
function onAudio(samples) {
  if (ears) ears.postMessage({ type: 'audio', samples });
}

// ------------------------------------------------------------------ the conversation

const brain = new Brain(config, getKey, getElevenKey, getGroqKey);
let store = null; let agent = null; let workspace = null; let wsWin = null;
let voiceConv = null; // the chat that voice requests go into (kept for 10 minutes)

/** Screen share: a ~1280px JPEG of the main screen (base64), straight from Windows — no picker needed. */
async function captureScreen() {
  const d = screen.getPrimaryDisplay();
  const k = Math.min(1, 1280 / d.size.width);
  const sources = await desktopCapturer.getSources({ types: ['screen'], thumbnailSize: { width: Math.round(d.size.width * k), height: Math.round(d.size.height * k) } });
  const src = sources.find((s) => String(s.display_id) === String(d.id)) || sources[0];
  if (!src || src.thumbnail.isEmpty()) return null;
  return src.thumbnail.toJPEG(72).toString('base64');
}

/** PDF from HTML using Chromium's own print engine. */
async function printPdf(html) {
  const w = new BrowserWindow({ show: false, webPreferences: { offscreen: true, javascript: false } });
  try {
    await w.loadURL('data:text/html;charset=utf-8,' + encodeURIComponent(html));
    return await w.webContents.printToPDF({ pageSize: 'A4', printBackground: true, margins: { marginType: 'none' }, preferCSSPageSize: true });
  } finally { w.destroy(); }
}

function initAgent() {
  store = new Store(app.getPath('userData'));
  store.on('change', (data) => send(settings, 'app:data', data));
  agent = new Agent({
    brain, store, config, printPdf,
    launch: async (name) => { const r = brain.open(name.toLowerCase()); return { ok: !/couldn't/i.test(r.text) }; },
    foreground: process.platform === 'win32' ? () => helper.foreground() : null,
    timer: (s) => setTimer(s),
    clicker: (cmd) => clicker(cmd),
    onActivity: (a) => send(settings, 'app:activity', a),
    screenshot: captureScreen,
    sound: (kind) => send(settings, 'app:sound', kind),
  });
  // Nebula Workspace: RovBots run on the same task engine and store (tasks tagged with their bot).
  workspace = new Workspace({
    dir: app.getPath('userData'), store, brain, config, AgentClass: Agent, engine: { step: agentStep, toolMsg: agentToolMsg, TOOLS: AGENT_TOOLS },
    agentDeps: {
      printPdf, launch: async (name) => { const r = brain.open(name.toLowerCase()); return { ok: !/couldn't/i.test(r.text) }; },
      foreground: process.platform === 'win32' ? () => helper.foreground() : null,
      timer: (s) => setTimer(s), clicker: (cmd) => clicker(cmd), screenshot: null,
      onActivity: () => workspace && workspace.changed(), sound: (kind) => send(wsWin, 'ws:sound', kind), hasKey: () => !!getKey(),
    },
    notify: wsNotify, fetchText: wsFetch, encrypt, decrypt,
  });
  workspace.on('change', () => {
    if (wsWin && !wsWin.isDestroyed() && wsWin.isVisible()) send(wsWin, 'ws:state', workspace.snapshot());
    syncAwake();
    // A question answered somewhere else (the Workspace window, the phone) takes the bot back off the notch.
    if (botPing && (botPing.kind === 'need' || botPing.kind === 'ask')) { const t = botPing.taskId && workspace.store.task(botPing.taskId); if (!t || t.status !== 'REQUIRES_INPUT') botPingDone(); }
  });
}

// ------------------------------------------------------------------ Nebula Workspace window
function openWorkspace(open) {
  if (Date.now() - lastUpdateCheck > 10 * 60000) updateCheck();
  if (wsWin && !wsWin.isDestroyed()) {
    if (wsWin.isMinimized()) wsWin.restore();
    wsWin.show(); wsWin.focus();
    if (open) send(wsWin, 'ws:open', open);
    return;
  }
  const wa = screen.getPrimaryDisplay().workArea;
  const small = wa.width < 1440 || wa.height < 900;
  wsWin = new BrowserWindow({
    width: Math.min(1380, wa.width), height: Math.min(880, wa.height), minWidth: Math.min(1000, wa.width), minHeight: Math.min(640, wa.height), title: 'Nebula Workspace',
    backgroundColor: workspace.data.profile.onboarded ? '#0B0A10' : '#5200F4', icon: iconPath(), show: false,
    titleBarStyle: 'hidden', titleBarOverlay: { color: '#00000000', symbolColor: '#FFFFFF', height: 44 },
    webPreferences: { ...baseWebPrefs, backgroundThrottling: true },
  });
  wsWin.loadFile(asset('workspace.html'), open ? { query: { open: JSON.stringify(open) } } : undefined);
  wsWin.once('ready-to-show', () => { if (small) wsWin.maximize(); wsWin.show(); });
  wsWin.on('show', () => send(wsWin, 'ws:state', workspace.snapshot()));
  wsWin.on('closed', () => { if (callSession) { callSession.end(); callSession = null; } if (meetSession) { meetSession.end(); meetSession = null; } syncAwake(); });
  // Meetings: the page asks for the screen's sound; on Windows Nebula hands it the system audio (loopback).
  wsWin.webContents.session.setDisplayMediaRequestHandler((_req, cb) => {
    desktopCapturer.getSources({ types: ['screen'] }).then((src) => cb(src[0] ? { video: src[0], audio: process.platform === 'win32' ? 'loopback' : undefined } : {})).catch(() => cb({}));
  });
  wsWin.webContents.setWindowOpenHandler(({ url }) => { if (/^https?:/.test(url)) shell.openExternal(url); return { action: 'deny' }; });
}
// ---------------------------------------------------------------- bots ping the notch
// When a bot needs you (an approval or a question), finishes or gets stuck, its character pops out of the island
// with what it wants and real buttons (Allow / Deny / Open). Only when the Workspace window isn't in front.
let botShapes = null;
function shapesFor(i) {
  if (!botShapes) { try { const w = {}; new Function('window', fs.readFileSync(asset('ws-shapes.js'), 'utf8'))(w); botShapes = w.NB_SHAPES.chars; } catch { botShapes = []; } }
  return botShapes.length ? botShapes[((i | 0) % botShapes.length + botShapes.length) % botShapes.length] : null;
}
let botPing = null;
function pingIsland(extra, title, body) {
  if (!island || island.isDestroyed() || !extra || !extra.botId) return;
  if (wsWin && !wsWin.isDestroyed() && wsWin.isFocused()) return;
  if (r3.gaming && configData.r3cketQuiet) return; // never pop over a game when quiet mode is on
  const b = workspace.bot(extra.botId); const sh = b && shapesFor(b.shape); if (!b || !sh) return;
  const t = extra.taskId ? workspace.store.task(extra.taskId) : null;
  const card = t && t.input && t.input.kind === 'approval' ? t.input.card : null;
  botPing = { id: Date.now(), kind: extra.kind, botId: b.id, taskId: extra.taskId || null, name: b.name, color: b.color, d: sh.d, cap: sh.cap || '', capc: sh.capc || '', e: sh.e,
    title: String(title || ''), body: String(body || '').replace(/\s+/g, ' ').slice(0, 160), approval: !!card, risk: card ? card.risk : '', always: !!(card && card.always),
    options: t && t.input && t.input.kind === 'question' ? (t.input.options || []).slice(0, 3) : [] };
  island.showInactive();
  send(island, 'island:bot', botPing);
}
function botPingDone() { botPing = null; send(island, 'island:bot', null); applyIslandMode(); }
// ---------------------------------------------------------------- keep the PC awake while bots work
// While any bot task is running or queued, the system isn't allowed to sleep from being idle (the screen may still
// turn off). As soon as the work is done, normal sleep comes back. Closing a laptop's lid still sleeps it.
let awakeId = null;
let callSession = null;
let meetSession = null;
function botsBusy() {
  try { return workspace.data.settings.keepAwake !== false && (!!callSession || !!meetSession || workspace.tasks().some((t) => t.status === 'IN_PROGRESS' || t.status === 'QUEUED')); } catch { return false; }
}
function syncAwake() {
  const want = botsBusy();
  const { powerSaveBlocker } = require('electron');
  if (want && awakeId === null) { awakeId = powerSaveBlocker.start('prevent-app-suspension'); log('ws', 'bots working: keeping the PC awake'); }
  else if (!want && awakeId !== null) { if (powerSaveBlocker.isStarted(awakeId)) powerSaveBlocker.stop(awakeId); awakeId = null; log('ws', 'bots done: normal sleep again'); }
}

function wsNotify(title, body, open, extra) {
  try { pingIsland(extra && { ...extra, taskId: open && open.taskId }, title, body); } catch (e) { log('ws', `ping: ${e.message}`); }
  if (!workspace.data.settings.notifyOn || !Notification.isSupported()) return;
  if (wsWin && !wsWin.isDestroyed() && wsWin.isFocused()) return;
  const n = new Notification({ title, body: String(body || '').slice(0, 180) });
  n.on('click', () => openWorkspace(open)); n.show();
}
async function wsFetch(url) {
  const ctl = new AbortController(); const t = setTimeout(() => ctl.abort(), 15000);
  try {
    const r = await fetch(url, { signal: ctl.signal, redirect: 'follow', headers: { 'User-Agent': 'Mozilla/5.0 NebulaWorkspace' } });
    if (!r.ok) throw new Error(`That page answered ${r.status}.`);
    if (!/text|html|json|xml/i.test(r.headers.get('content-type') || 'text/html')) throw new Error('That link isn\'t a web page or text.');
    const buf = Buffer.from(await r.arrayBuffer()); return buf.slice(0, 3 * 1024 * 1024).toString('utf8');
  } finally { clearTimeout(t); }
}
async function wsSaveJson(name, obj) {
  const r = await dialog.showSaveDialog(wsWin, { defaultPath: path.join(app.getPath('documents'), name), filters: [{ name: 'Nebula file', extensions: ['json'] }] });
  if (r.canceled || !r.filePath) return null;
  fs.writeFileSync(r.filePath, JSON.stringify(obj, null, 2)); return r.filePath;
}
async function wsOpenJson() {
  const r = await dialog.showOpenDialog(wsWin, { properties: ['openFile'], filters: [{ name: 'Nebula file', extensions: ['json'] }] });
  if (r.canceled || !r.filePaths[0]) return null;
  return JSON.parse(fs.readFileSync(r.filePaths[0], 'utf8'));
}

/** One click: download the new installer and run it (Windows), or swap the AppImage (Linux). Anything else opens the page. */
async function installUpdate() {
  if (!update) return;
  const base = `https://github.com/${support.REPO}/releases/download/desktop/`;
  const appImage = process.platform === 'linux' && process.env.APPIMAGE;
  if (process.platform !== 'win32' && !appImage) { shell.openExternal(update.url); return; }
  if (process.platform === 'win32' && process.env.PORTABLE_EXECUTABLE_FILE) { shell.openExternal(update.url); return; } // portable: just get the new file
  const name = process.platform === 'win32' ? 'Nebula-Setup.exe' : 'Nebula-Linux.AppImage';
  const dest = process.platform === 'win32' ? path.join(app.getPath('temp'), `Nebula-Setup-${update.version}.exe`) : `${appImage}.new`;
  updateProgress = { pct: 0, version: update.version }; broadcastSettings();
  const r = await fetch(base + name, { redirect: 'follow' });
  if (!r.ok) throw new Error(`Download failed (${r.status})`);
  const total = Number(r.headers.get('content-length')) || 0; let got = 0; let lastSent = 0;
  const out = fs.createWriteStream(dest);
  for await (const chunk of r.body) {
    got += chunk.length; out.write(chunk);
    if (total && Date.now() - lastSent > 400) { lastSent = Date.now(); updateProgress = { pct: Math.round(got / total * 100), version: update.version }; broadcastSettings(); }
  }
  await new Promise((res, rej) => out.end((e) => (e ? rej(e) : res())));
  if (total && got < total) throw new Error('The download was cut short.');
  updateProgress = { pct: 100, version: update.version, installing: true }; broadcastSettings();
  if (process.platform === 'win32') {
    // The one-click installer closes the running Nebula, installs, and starts the new one.
    spawn(dest, ['--updated'], { detached: true, stdio: 'ignore' }).unref();
    setTimeout(() => { app.isQuitting = true; app.quit(); }, 800);
  } else {
    fs.chmodSync(dest, 0o755); fs.renameSync(dest, appImage);
    app.relaunch({ execPath: appImage }); app.exit(0);
  }
}
function wireWorkspace() {
  const W = () => workspace;
  const safe = (fn) => async (_e, a) => { try { return { ok: true, value: await fn(a || {}) } } catch (e) { log('ws', e.message); return { ok: false, error: e.message } } };
  ipcMain.handle('ws:init', () => W().snapshot());
  ipcMain.handle('ws:profile', safe((p) => { W().setProfile(p); if (p.name && !configData.userName) config.set('userName', String(p.name).slice(0, 40)); return true; }));
  ipcMain.handle('ws:settings', safe((p) => W().setSettings(p)));
  ipcMain.handle('ws:bot-save', safe((b) => W().saveBot(b).id));
  ipcMain.handle('ws:quick-create', safe((o) => W().quickCreate(o)));
  // ---- calls with bots (same brain and key as the rest of Nebula)
  const callEmit = (ev) => send(wsWin, 'ws:call', ev);
  ipcMain.handle('ws:call-start', safe(({ botIds }) => {
    if (callSession) callSession.end();
    if (!getKey()) throw new Error('Add your AI key in Nebula settings first — calls use the same key.');
    callSession = new CallSession({ ws: W(), brain, botIds, emit: callEmit, speak: async (bot, v, text) => {
      try { await brain.speak(text, (buf, last) => { callEmit({ type: 'audio', botId: bot.id, b64: buf.toString('base64'), last }); }, { voice: v.voice, tone: v.tone }); }
      catch (e) { callEmit({ type: 'say-fallback', botId: bot.id, text, problem: e.spoken || e.message }); }
    } });
    if (!callSession.botIds.length) { callSession = null; throw new Error('No bot to call.'); }
    return callSession.state();
  }));
  ipcMain.handle('ws:call-hear', safe(async ({ b64 }) => {
    if (!callSession) throw new Error('The call has ended.');
    const text = await brain.transcribe(Buffer.from(String(b64 || ''), 'base64'));
    if (text && !/^(thank you\.?|thanks for watching\.?|you\.?)$/i.test(text.trim())) callSession.hear(text).catch((e) => log('call', e.message)); // ignore Whisper's silence hallucinations
    return text;
  }));
  ipcMain.handle('ws:call-text', safe(({ text }) => { if (!callSession) throw new Error('The call has ended.'); callSession.hear(text).catch((e) => log('call', e.message)); return true; }));
  ipcMain.handle('ws:call-interrupt', safe(() => { if (callSession) callSession.interrupt(); return true; }));
  ipcMain.handle('ws:call-add', safe(({ botId }) => { if (!callSession || !callSession.add(botId)) throw new Error('Couldn\'t add that bot (calls take up to 6).'); return callSession.state(); }));
  ipcMain.handle('ws:call-remove', safe(({ botId }) => { if (callSession) callSession.remove(botId); return callSession ? callSession.state() : null; }));
  ipcMain.handle('ws:voice-preview', safe(async ({ name, voice, tone }) => {
    if (!getKey()) throw new Error('Add your AI key in Nebula settings first.');
    const clips = []; await brain.speak(`Hi, I'm ${String(name || 'your bot').slice(0, 40)}. This is how I sound on a call.`, (buf) => { clips.push(buf.toString('base64')); }, { voice, tone });
    return clips;
  }));
  // ---- bring a bot to a meeting (it listens on this PC; it doesn't join as a participant)
  const meetEmit = (ev) => send(wsWin, 'ws:meet', ev);
  ipcMain.handle('ws:meet-start', safe(({ botId, title }) => {
    if (!getKey()) throw new Error('Add your AI key in Nebula settings first.');
    if (meetSession) meetSession.end();
    meetSession = new MeetingSession({ ws: W(), brain, botId, title, emit: meetEmit });
    if (wsWin) wsWin.webContents.setBackgroundThrottling(false);
    syncAwake(); return meetSession.state();
  }));
  ipcMain.handle('ws:meet-hear', safe(async ({ who, b64 }) => {
    if (!meetSession) throw new Error('The meeting has ended.');
    const text = await brain.transcribe(Buffer.from(String(b64 || ''), 'base64'));
    meetSession.heard(who, text); return text;
  }));
  ipcMain.handle('ws:meet-ask', safe(({ q }) => { if (!meetSession) throw new Error('The meeting has ended.'); return meetSession.ask(q); }));
  ipcMain.handle('ws:meet-pause', safe(({ paused }) => { if (meetSession) meetSession.paused = !!paused; return true; }));
  ipcMain.handle('ws:meet-end', safe(() => { const r = meetSession ? meetSession.end() : null; meetSession = null; if (wsWin) wsWin.webContents.setBackgroundThrottling(true); syncAwake(); return r; }));
  ipcMain.handle('ws:call-end', safe(() => { const r = callSession ? callSession.end() : null; callSession = null; return r; }));
  ipcMain.handle('ws:read', safe(({ botId }) => { W().markRead(botId); return true; }));
  ipcMain.handle('ws:template', safe(({ key }) => W().installTemplate(key).id));
  ipcMain.handle('ws:bot-act', safe(async ({ id, act, arg }) => {
    if (act === 'export') { const o = W().botAct(id, 'export'); const f = await wsSaveJson(`${o.bot.name}.rovbot.json`, o); return f; }
    const r = W().botAct(id, act, arg); return r && r.id;
  }));
  ipcMain.handle('ws:bot-import', safe(async () => { const o = await wsOpenJson(); return o ? W().importBot(o).id : null; }));
  ipcMain.handle('ws:chat', safe(({ botId, cid, text, replyTo }) => W().chat(botId, cid, String(text || '').slice(0, 60000), replyTo)));
  ipcMain.handle('ws:new-chat', safe(({ botId }) => store.newConversation({ botId }).id));
  ipcMain.handle('ws:conv-act', safe(async ({ cid, act, arg }) => {
    const c = store.conversation(cid); if (!c || !c.botId) throw new Error('No such chat');
    if (act === 'rename') c.title = String(arg || c.title).slice(0, 80);
    if (act === 'pin') c.pinned = !c.pinned;
    if (act === 'archive') c.archived = !c.archived;
    if (act === 'delete') { agent.stop(cid, true); workspace.agent.stop(cid, true); store.deleteConversation(cid); return true; }
    if (act === 'stop') workspace.agent.stop(cid);
    if (act === 'react') { const m = c.messages.find((x) => x.id === arg.mid); if (m) { m.reactions = m.reactions || {}; if (m.reactions[arg.emoji]) delete m.reactions[arg.emoji]; else m.reactions[arg.emoji] = 1; } }
    if (act === 'branch') { const i = c.messages.findIndex((x) => x.id === arg); const nc = store.newConversation({ botId: c.botId, title: `${c.title} (branch)` }); nc.messages = JSON.parse(JSON.stringify(c.messages.slice(0, i + 1))); store.save(); return nc.id; }
    if (act === 'truncate') { const i = c.messages.findIndex((x) => x.id === arg); if (i >= 0) c.messages = c.messages.slice(0, i); }
    if (act === 'export') {
      const bot = W().bot(c.botId); const md = `# ${c.title}\n\n${c.messages.map((m) => `**${m.role === 'user' ? (W().data.profile.name || 'You') : bot?.name || 'Bot'}** · ${new Date(m.at).toLocaleString('en-GB')}\n\n${m.text}`).join('\n\n---\n\n')}\n`;
      const r = await dialog.showSaveDialog(wsWin, { defaultPath: path.join(app.getPath('documents'), `${c.title.replace(/[<>:"/\\|?*]/g, '')}.md`), filters: [{ name: 'Markdown', extensions: ['md'] }] });
      if (!r.canceled && r.filePath) fs.writeFileSync(r.filePath, md); return r.filePath || null;
    }
    store.save(); return true;
  }));
  ipcMain.handle('ws:assign', safe((o) => W().assign({ ...o, source: o.source || 'you' }).id));
  ipcMain.handle('ws:task-act', safe(({ id, act, arg }) => !!W().taskAct(id, act, arg)));
  ipcMain.handle('ws:answer', safe(({ taskId, choices, edited }) => W().answer(taskId, choices, edited)));
  ipcMain.handle('ws:knowledge', safe(async ({ botId, act, kid, text, title, url, category }) => {
    if (act === 'note') return W().addKnowledge(botId, { kind: 'note', title, text, category }).id;
    if (act === 'url') return (await W().addUrl(botId, String(url || '').trim(), category)).id;
    if (act === 'files') {
      const r = await dialog.showOpenDialog(wsWin, { properties: ['openFile', 'multiSelections'], filters: [{ name: 'Text files', extensions: ['txt', 'md', 'csv', 'tsv', 'json', 'html', 'htm', 'xml', 'log', 'yaml', 'yml', 'js', 'ts', 'py', 'java', 'kt', 'c', 'cpp', 'cs', 'go', 'rs', 'sql', 'css', 'srt', 'vtt'] }, { name: 'All files', extensions: ['*'] }] });
      const errors = []; let n = 0;
      for (const f of r.canceled ? [] : r.filePaths) { try { W().addKnowledge(botId, { kind: 'file', path: f, category }); n++; } catch (e) { errors.push(e.message); } }
      if (errors.length && !n) throw new Error(errors.join(' '));
      return { added: n, errors };
    }
    if (act === 'remove') return W().removeKnowledge(botId, kid);
    if (act === 'edit') return W().setKnowledge(botId, kid, { category, title });
    if (act === 'preview') return W().knowledgeText(kid).slice(0, 20000);
    return null;
  }));
  ipcMain.handle('ws:memory', safe(({ botId, act, mid, text }) => W().memoryAct(botId, act, mid, text)));
  ipcMain.handle('ws:skill-save', safe(({ skill, applyAll }) => W().saveSkill(skill, applyAll !== false).id));
  ipcMain.handle('ws:skill-act', safe(async ({ id, act, arg }) => {
    if (act === 'export') { const o = W().skillAct(id, 'export'); return wsSaveJson(`${o.skill.name}.skill.json`, o); }
    const r = W().skillAct(id, act, arg); return r && r.id;
  }));
  ipcMain.handle('ws:skill-import', safe(async () => { const o = await wsOpenJson(); return o ? W().importSkill(o).id : null; }));
  ipcMain.handle('ws:skill-template', safe(({ i }) => W().installSkillTemplate(i).id));
  ipcMain.handle('ws:skill-ai', safe(({ text }) => W().draftSkill(text)));
  ipcMain.handle('ws:instructions-ai', safe(({ text, role }) => W().draftInstructions(text, role)));
  ipcMain.handle('ws:routine-save', safe((r) => W().saveRoutine(r).id));
  ipcMain.handle('ws:routine-act', safe(({ id, act }) => { const r = W().routineAct(id, act); return r && r.id; }));
  ipcMain.handle('ws:team-save', safe((t) => W().saveTeam(t).id));
  ipcMain.handle('ws:team-act', safe(({ id, act, arg }) => { const r = W().teamAct(id, act, arg); return r && r.id; }));
  ipcMain.handle('ws:pin', safe(({ kind, id }) => W().pin(kind, id)));
  ipcMain.handle('ws:dismiss', safe(({ key }) => W().dismiss(key)));
  ipcMain.handle('ws:file', safe(({ id, act }) => {
    const f = store.file(id); if (!f) throw new Error('That file is gone');
    if (act === 'open') shell.openPath(f.path); if (act === 'show') shell.showItemInFolder(f.path); if (act === 'delete') store.deleteFile(id); return true;
  }));
  ipcMain.handle('ws:test', safe(async ({ what }) => {
    if (what === 'ai') { const r = await brain.test(getKey()); return r; }
    if (what === 'web') { const r = await brain.search('Nebula Workspace test'); return `${r.sources.length} sources found`; }
    if (what === 'files') { fs.accessSync(store.filesDir, fs.constants.W_OK); return `Files folder is writable: ${store.filesDir}`; }
    return 'ok';
  }));
  ipcMain.handle('ws:mcp', safe(({ act, ...a }) => W().mcpAct(act, a)));
  ipcMain.handle('ws:slack', safe(({ act, ...a }) => W().slackAct(act, a)));
  ipcMain.handle('ws:mcp-parse', safe(({ text }) => require('./mcp').parseConfig(text)));
  ipcMain.handle('ws:mcp-folder', safe(async () => { const r = await dialog.showOpenDialog(wsWin, { properties: ['openDirectory'] }); return r.canceled ? null : r.filePaths[0]; }));
  ipcMain.handle('ws:mcp-check', safe(async () => {
    const { execFile } = require('child_process');
    const ver = (cmd) => new Promise((res) => execFile(cmd, ['--version'], { shell: process.platform === 'win32', timeout: 8000, windowsHide: true }, (e, out) => res(e ? null : String(out).trim().split('\n')[0].slice(0, 40))));
    const [node, npx, uvx] = await Promise.all([ver('node'), ver('npx'), ver('uvx')]);
    return { node, npx, uvx };
  }));
  ipcMain.on('ws:voice', () => startSession('workspace'));
  ipcMain.on('ws:open-nebula', (_e, view) => openApp(view));
  ipcMain.on('ws:files-folder', () => shell.openPath(store.filesDir));
}

const session = {
  active: false, phase: 'idle', transcript: '', reply: '', sources: [], error: '',
  listening: 0, lastEnd: 0, endTimer: null, token: 0,
  speechId: 0, barged: false, cutOn: '', // Voice Interrupt
};
const timer = { endsAt: 0, label: '', handle: null };

// ------------------------------------------------------------------ updates & reports
let update = null; let notifiedUpdate = ''; let lastCrash = ''; let updateCheck = async () => {}; let lastUpdateCheck = 0; let updateProgress = null;
process.on('uncaughtException', (e) => {
  try { fs.writeFileSync(path.join(app.getPath('userData'), 'last-crash.txt'), `${e && e.stack || e}`.slice(0, 4000)); } catch { /* */ }
  log('uncaught', e);
});

// ------------------------------------------------------------------ now playing
const { findCover, cleanArtist } = require('./covers');
let nowPlaying = null; let mediaTimer = null; let lastArt = ''; let coverFor = '';
// Mood PLAY: what's playing here, on the TV (the TV remote controls it).
const mood = new MoodPlay({
  lanIp: () => lanAddress(), media: () => nowPlaying, deviceName: require('os').hostname(), pagePath: moodPagePath(app),
  control: async (c) => { if (mediaSource()) { await mediaSource().mediaControl(c); if (c !== 'toggle') await mediaSource().mediaReset(); setTimeout(pollMedia, 350); } },
  getTvs: () => configData.moodTvs || {}, saveTvs: (o) => { configData.moodTvs = o; saveConfig(); },
  getTheme: () => configData.moodTheme || 'auto', setTheme: (t) => { configData.moodTheme = t; saveConfig(); },
  onChange: (st) => { send(settings, 'mood:state', st); if (island) send(island, 'island:mood', st.mode !== 'idle'); },
});
// Windows: its media controls (through the helper). Linux: MPRIS via playerctl.
const linuxMedia = process.platform === 'linux' ? new (require('./linux').LinuxMedia)() : null;
const mediaSource = () => (process.platform === 'win32' ? helper : linuxMedia);
async function pollMedia() {
  clearTimeout(mediaTimer);
  if (!mediaSource() || configData.islandMusic === false || quitting) { mediaTimer = setTimeout(pollMedia, 10000); return; }
  let wait = 4000;
  try {
    const m = await mediaSource().media();
    if (m && !m.none && m.title) {
      const trackKey = `${m.title}|${m.artist}`;
      if (m.art) { lastArt = m.art; coverFor = trackKey; }
      else if (coverFor !== trackKey) { lastArt = ''; }
      m.artist = cleanArtist(m.artist);
      const next = { ...m, art: m.art || lastArt };
      // No cover from the app (YouTube in a browser…): look it up, then show it when it arrives.
      if (!next.art && coverFor !== trackKey) {
        coverFor = trackKey;
        findCover(m.title, m.artist).then((d) => { if (d && coverFor === trackKey && nowPlaying && `${nowPlaying.title}|${nowPlaying.artist}` === `${m.title}|${m.artist}`) { lastArt = d; nowPlaying = { ...nowPlaying, art: d }; pushIslandState(); } });
      }
      const changed = !nowPlaying || nowPlaying.title !== next.title || nowPlaying.playing !== next.playing || Math.abs((nowPlaying.pos || 0) - (next.pos || 0)) > 3000;
      const wasPlaying = nowPlaying && nowPlaying.playing;
      nowPlaying = next;
      if (changed) { pushIslandState(); if (wasPlaying !== next.playing) applyIslandMode(); }
      wait = next.playing ? 1500 : 3000;
    } else if (nowPlaying) { nowPlaying = null; lastArt = ''; pushIslandState(); applyIslandMode(); }
  } catch (e) { log('media', e.message); }
  mediaTimer = setTimeout(pollMedia, wait);
}

// ------------------------------------------------------------------ sports
const { Sports, LEAGUES, teams: sportsTeamList } = require('./sports');
let sportsGames = [];
const sports = new Sports({
  getTeams: () => configData.sportsTeams,
  onLearn: (list) => { config.set('sportsTeams', list); broadcastSettings(); },
  enabled: () => !!configData.sportsOn,
  events: () => configData.sportsEvents !== false,
  onChange: (games) => { sportsGames = games; pushIslandState(); applyIslandMode(); },
  onGoal: (score) => {
    if (!configData.sportsGoals || !score.label || !island) return;
    if (r3.gaming && configData.r3cketQuiet) return;
    island.showInactive();
    send(island, 'island:goal', score);
  },
  log: (...a) => log(...a),
});

// ------------------------------------------------------------------ desktop widgets
let widgets = null;
let widgetTimer = null;
function widgetState() {
  const tasks = store.snapshot().tasks.slice(0, 8).map((t) => ({ id: t.id, title: t.title, status: t.status, progress: t.progress, summary: String(t.summary || '').slice(0, 120), updatedAt: t.updatedAt }));
  return {
    session: { active: session.active, phase: session.phase },
    media: configData.islandMusic !== false ? nowPlaying : null,
    games: configData.sportsOn ? sportsGames : [], fixtures: configData.sportsOn ? (sports.fixtures || []) : [],
    following: (configData.sportsTeams || []).length, tasks, userName: configData.userName || '',
  };
}
/** Coalesced: many changes in a burst become one update a moment later. */
function pushWidgets() {
  if (!widgets || !widgets.wins.size || widgetTimer) return;
  widgetTimer = setTimeout(() => { widgetTimer = null; widgets.push(widgetState()); }, 250);
}

function pushIslandState() {
  pushWidgets();
  if (mood.server) mood.update(); // the TV follows what's playing
  send(island, 'island:state', {
    lite: liteMode(), active: session.active, phase: session.phase, transcript: session.transcript, reply: session.reply,
    sources: session.sources, timerEndsAt: timer.endsAt, intensity: configData.intensity,
    hasKey: !!getKey(), hotkey: registeredHotkey || configData.hotkey, wakeEnabled: configData.wakeEnabled && !!wake,
    gaming: r3.gaming, game: r3.exe, clicker: clickerState, clickHotkey: configData.clickHotkey,
    hud: r3.gaming && configData.r3cketHud ? { ...r3.hud, since: r3.since, boosts: r3.boosts, crosshair: !!r3.crosshair } : null,
    followup: !!session.followup, screenShare: !!configData.screenShare,
    sports: configData.sportsOn ? sportsGames : [],
    media: configData.islandMusic !== false ? nowPlaying : null,
  });
  send(glow, 'vibrance:state', { active: session.active && !session.gaming, phase: session.phase, intensity: configData.intensity });
}

function setPhase(phase, extra = {}) {
  Object.assign(session, { phase }, extra);
  pushIslandState();
}

function toggleSession(source) {
  if (session.active) {
    if (session.phase === 'listening' && session.listening) { if (ears) ears.postMessage({ type: 'finish' }); }
    else endSession();
  } else {
    startSession(source);
  }
}

function startSession(source, typed) {
  clearTimeout(session.endTimer);
  if (Date.now() - session.lastEnd > 90_000) brain.resetConversation(); // follow-ups within 90 s keep context
  session.token += 1;
  const follow = String(source).startsWith('followup');
  // A follow-up keeps Nebula's last answer on screen while it listens.
  Object.assign(session, { active: true, transcript: '', error: '', gaming: r3.gaming }, follow ? {} : { reply: '', sources: [] });
  if (!follow && source !== 'typed' && source !== 'preview') send(island, 'island:sound', 'wake');
  island.showInactive();
  if (!session.gaming) showGlow(); // R3cket: no full-screen effects over a game
  send(island, 'island:speak-stop');
  if (typed) {
    session.voice = false;
    session.listening = 0;
    session.transcript = typed;
    think(typed, session.token);
    return;
  }
  setPhase('listening');
  session.listening = session.token;
  if (!ears) startEars();
  // A follow-up only waits a few seconds for you to start talking; silence closes Nebula.
  if (!String(source).startsWith('followup')) session.voice = source !== 'typed';
  const wait = source === 'followup-asked' ? { waitSeconds: 8 } : source === 'followup' ? { waitSeconds: 5 } : source === 'typed' ? {} : { ignoreMs: 1200 };
  ears.postMessage({ type: 'listen', token: session.token, opts: wait });
  ears.postMessage({ type: 'levels', on: true });
  updateEar();
}

async function onUtterance(wav, token) {
  if (session.barged) return onInterrupt(wav, token);
  if (!wav) {
    // Silence after a follow-up just means you're done.
    if (session.followup) { session.followup = false; endSession(); return; }
    fail("I didn't catch that."); return;
  }
  session.followup = false;
  setPhase('thinking');
  try {
    const text = await brain.transcribe(wav);
    if (token !== session.token) return;
    if (!text || /^[\s.,!?]*$/.test(text)) { fail("I didn't catch that."); return; }
    session.transcript = text;
    pushIslandState();
    await think(text, token);
  } catch (e) {
    if (token === session.token) fail(e.spoken || 'Voice input hiccup. Try again.');
  }
}

/** What you said over Nebula: stop, or carry on the same conversation in the new direction. */
async function onInterrupt(wav, token) {
  session.barged = false;
  const cutOn = session.cutOn || ''; session.cutOn = '';
  setPhase('thinking');
  let text = '';
  try { if (wav) text = await brain.transcribe(wav); } catch (e) { log('interrupt', e.message); }
  if (token !== session.token) return;
  const clean = String(text || '').trim().replace(/[.!?]+$/, '').toLowerCase();
  if (!clean || interrupt.WHISPER_NOISE.has(clean)) return clarify(token); // couldn't make it out: ask, don't carry on
  session.transcript = text; pushIslandState();
  const kind = interrupt.classify(text);
  if (kind === interrupt.KIND.STOP) { setPhase('done', { reply: 'Okay.' }); session.endTimer = setTimeout(endSession, 1200); return; }
  await think(interrupt.followUp(kind, fixHeard(text), cutOn, configData.interruptAck !== false), token, text);
}

function clarify(token) {
  session.reply = 'Sorry — what was that?'; session.expectsAnswer = true;
  if (configData.speak) { setPhase('speaking'); speakOut(session.reply, token); } else finishTurn(token);
}

async function think(text, token, shown) {
  setPhase('thinking');
  send(island, 'island:sound', 'thinking');
  if (!shown) text = fixHeard(text);
  // Voice requests run through the same task engine as the app, so they show up in Chat and Tasks.
  const fresh = voiceConv && store.conversation(voiceConv) && Date.now() - store.conversation(voiceConv).updatedAt < 10 * 60_000;
  if (!fresh) voiceConv = store.newConversation().id;
  const r = await agent.submit(voiceConv, text);
  if (token !== session.token) return;
  const conv = store.conversation(voiceConv);
  const lastMsg = conv?.messages.filter((m) => m.role === 'assistant').pop();
  session.reply = r.text;
  session.sources = lastMsg?.sources || [];
  session.expectsAnswer = !!r.needsInput;
  if (r.close) {
    setPhase('done');
    session.endTimer = setTimeout(endSession, 1400);
    return;
  }
  if (configData.speak) {
    setPhase('speaking');
    speakOut(r.text, token);
  } else {
    finishTurn(token);
  }
}

function finishTurn(token) {
  if (token !== session.token || !session.active || session.barged) return;
  if (ears) ears.postMessage({ type: 'bargeStop' });
  // Conversation mode: after Nebula answers, keep listening a few seconds for a follow-up — no button needed.
  // If Nebula asked you something, it waits a little longer. Silence closes the island.
  if (session.voice && configData.followUps !== false) {
    const asked = session.expectsAnswer; session.expectsAnswer = false;
    session.followup = true;
    startSession(asked ? 'followup-asked' : 'followup');
    return;
  }
  if (session.expectsAnswer) { session.expectsAnswer = false; session.followup = true; startSession('followup-asked'); return; }
  setPhase('done');
  const hold = Math.min(25_000, 7_000 + session.reply.length * 40);
  session.endTimer = setTimeout(endSession, hold);
}

function fail(message) {
  send(island, 'island:sound', 'failure');
  setPhase('error', { reply: message });
  session.endTimer = setTimeout(endSession, 4_500);
}

function endSession() {
  clearTimeout(session.endTimer);
  if (ears) ears.postMessage({ type: session.listening ? 'cancel' : 'bargeStop' });
  session.listening = 0; session.followup = false; session.barged = false; session.speechId++;
  if (ears) ears.postMessage({ type: 'levels', on: false });
  session.token += 1;
  session.active = false;
  session.lastEnd = Date.now();
  setPhase('idle');
  send(island, 'island:speak-stop');
  setTimeout(() => {
    if (!session.active) {
      dropGlow(700); // after the light has drawn back into the island
      applyIslandMode();
    }
  }, 900); // let the glow fade and the island settle first
  updateEar();
}

function setTimer(seconds) {
  clearTimeout(timer.handle);
  if (!seconds) { timer.endsAt = 0; pushIslandState(); return; }
  timer.endsAt = Date.now() + seconds * 1000;
  timer.handle = setTimeout(() => {
    timer.endsAt = 0;
    pushIslandState();
    send(island, 'island:timer-done');
    showGlow('vibrance:pulse');
    dropGlow(4000);
    if (Notification.isSupported()) new Notification({ title: 'Nebula', body: "Time's up!", icon: iconPath() }).show();
  }, seconds * 1000);
  pushIslandState();
}

// ------------------------------------------------------------------ name coach

const COMMON_WORDS = new Set('the a an and or but if then this that these those there their they them is are was were be been am i you he she it we me my your his her our its to of in on at for with from by as so not no yes do does did have has had can could will would should may might just like what when where who why how all any some one two three hi hey hello okay ok please thanks thank good great nice well now here see say said tell ask make made get got go going come want need know think look time day today night play open call text send'.split(' '));
/** Mis-hearings of your name (learned by the name coach) become your name again. */
function fixHeard(text) {
  const name = configData.userName;
  if (!name) return text;
  let out = text;
  for (const h of configData.nameHeardAs || []) {
    if (!h || h.length < 3 || h.toLowerCase() === name.toLowerCase() || COMMON_WORDS.has(h.toLowerCase())) continue;
    // Only a capitalised word mid-sentence (how Whisper writes a name), never the start of a sentence.
    const cap = h.charAt(0).toUpperCase() + h.slice(1);
    out = out.replace(new RegExp(`(?<![.!?]\\s|^)\\b${cap.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}\\b`, 'g'), name);
  }
  return out;
}
/** Your name spelled the way it should be *said*, before the voice reads it. */
function forSpeech(text) {
  const name = configData.userName; const say = configData.nameSayAs;
  if (!name || !say || say.toLowerCase() === name.toLowerCase()) return text;
  return text.replace(new RegExp(`\\b${name.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}\\b`, 'gi'), say);
}

// ------------------------------------------------------------------ natural voice

let voiceProblem = '';
/** Speaks with Nebula's natural Gemini voice (streamed sentence by sentence to the island); falls back to the Windows voice. */
async function speakOut(text, token) {
  text = forSpeech(text);
  const id = ++session.speechId;
  // Voice Interrupt: listen lightly while Nebula talks (only for spoken conversations, with the mic already on).
  if (configData.interruptOn !== false && session.voice && ears) {
    ears.postMessage({ type: 'barge', token, tuning: interrupt.tuning(configData.interruptSens ?? 0.5, true) });
  }
  if (configData.voiceEngine !== 'system' && (getKey() || getElevenKey())) {
    let sent = 0;
    try {
      await brain.speak(text, (buf, last) => {
        if (token !== session.token || id !== session.speechId) return false;
        sent++;
        send(island, 'island:audio', { token, b64: buf.toString('base64'), last });
        return true;
      });
      voiceProblem = '';
      if (sent) return;
    } catch (e) {
      voiceProblem = e.spoken || e.message || 'Voice error';
      log('voice', voiceProblem, e.detail || '');
      if (sent) { send(island, 'island:audio', { token, b64: null, last: true }); return; }
    }
  }
  if (token === session.token && id === session.speechId) send(island, 'island:speak', { text, voice: configData.voice, token });
}

// ------------------------------------------------------------------ R3cket game mode

const helper = new WinHelper(path.join(app.getPath('userData'), 'helper'));
const r3 = { gaming: false, exe: '' };
const clickerState = { running: false, clicks: 0, interval: 100 };
let clickPoll = null;

async function pollForeground() {
  if (process.platform !== 'win32' || !configData.r3cket) { if (r3.gaming) setGaming(false, ''); return; }
  const fg = await helper.foreground();
  if (!fg.exe || fg.exe === 'nebula' || fg.exe === 'electron' || fg.exe === 'powershell') return; // our own windows
  const games = (configData.games || []).map((g) => String(g).toLowerCase().replace(/\.exe$/, ''));
  const gaming = games.includes(fg.exe) || isGamePath(fg.path) || (fg.fullscreen && !NOT_GAMES.has(fg.exe));
  if (gaming !== r3.gaming || (gaming && fg.exe !== r3.exe)) setGaming(gaming, fg.exe);
}

function setGaming(on, exe) {
  const was = r3.gaming;
  r3.gaming = on; r3.exe = on ? exe : '';
  if (!on && clickerState.running) clicker('stop');
  if (on) enterGame(exe); else if (was) exitGame();
  applyIslandMode();
  pushIslandState();
}

// ---- R3cket boosts (Windows)
const run = (cmd, args) => new Promise((res) => execFile(cmd, args, { windowsHide: true, timeout: 8000 }, (e, out) => res(e ? '' : String(out))));
async function enterGame(exe) {
  r3.since = Date.now(); r3.hud = { cpu: null, ram: null, ping: null };
  r3.boosts = [];
  if (configData.r3cketPower) {
    const n = await helper.boost(exe).catch(() => 0);
    if (n) r3.boosts.push('priority');
    const cur = /([0-9a-f]{8}-[0-9a-f-]{27})/i.exec(await run('powercfg', ['/getactivescheme']));
    if (cur && !/8c5e7fda-e8bf-4a96-9a85-a6e23a8c635c/i.test(cur[1])) {
      r3.prevScheme = cur[1];
      await run('powercfg', ['/setactive', 'SCHEME_MIN']); // Windows' "High performance" plan
      if (/8c5e7fda/i.test(await run('powercfg', ['/getactivescheme']))) r3.boosts.push('power');
    }
  }
  if (configData.r3cketHud) startHud();
  log('R3cket on', exe, r3.boosts.join(','));
  pushIslandState();
}
async function exitGame() {
  stopHud(); showCrosshair(false);
  if (r3.prevScheme) { await run('powercfg', ['/setactive', r3.prevScheme]); r3.prevScheme = null; }
  r3.boosts = [];
}
let hudTimer = null; let lastCpu = null;
function cpuSample() { return os.cpus().reduce((a, c) => { const t = Object.values(c.times).reduce((x, y) => x + y, 0); return { idle: a.idle + c.times.idle, total: a.total + t }; }, { idle: 0, total: 0 }); }
function pingOnce() {
  return new Promise((res) => {
    const t = Date.now(); const s = net.connect({ host: '1.1.1.1', port: 443 });
    const done = (v) => { s.destroy(); res(v); };
    s.setTimeout(1500, () => done(null)); s.once('connect', () => done(Date.now() - t)); s.once('error', () => done(null));
  });
}
function startHud() {
  stopHud(); lastCpu = cpuSample();
  const tick = async () => {
    const c = cpuSample(); const di = c.idle - lastCpu.idle; const dt = c.total - lastCpu.total; lastCpu = c;
    r3.hud = { cpu: dt > 0 ? Math.round(100 * (1 - di / dt)) : null, ram: Math.round(100 * (1 - os.freemem() / os.totalmem())), ping: await pingOnce() };
    pushIslandState();
  };
  tick(); hudTimer = setInterval(tick, 3000);
}
function stopHud() { clearInterval(hudTimer); hudTimer = null; }

// Crosshair: a tiny click-through window in the middle of the screen.
let cross = null;
function showCrosshair(on) {
  if (!on) { if (cross && !cross.isDestroyed()) cross.destroy(); cross = null; r3.crosshair = false; pushIslandState(); return; }
  if (cross && !cross.isDestroyed()) return;
  const b = primaryBounds(); const S = 44;
  cross = new BrowserWindow({ x: Math.round(b.x + b.width / 2 - S / 2), y: Math.round(b.y + b.height / 2 - S / 2), width: S, height: S,
    transparent: true, frame: false, resizable: false, movable: false, focusable: false, skipTaskbar: true, hasShadow: false,
    alwaysOnTop: true, show: false, backgroundColor: '#00000000', webPreferences: { javascript: false } });
  cross.setAlwaysOnTop(true, 'screen-saver'); cross.setIgnoreMouseEvents(true);
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="44" height="44"><g stroke-linecap="round"><g stroke="#000" stroke-opacity=".6" stroke-width="4"><path d="M22 6v10M22 28v10M6 22h10M28 22h10"/></g><g stroke="#B8FF3D" stroke-width="2"><path d="M22 6v10M22 28v10M6 22h10M28 22h10"/></g></g><circle cx="22" cy="22" r="1.8" fill="#B8FF3D"/></svg>`;
  cross.loadURL('data:text/html,' + encodeURIComponent(`<body style="margin:0;background:transparent">${svg}</body>`));
  cross.once('ready-to-show', () => cross && cross.showInactive());
  r3.crosshair = true; pushIslandState();
}

/** start | stop | faster | slower → a sentence for Nebula to say. */
async function clicker(cmd) {
  if (process.platform !== 'win32') return 'Auto-click works on Windows only.';
  if (cmd === 'faster') configData.clickInterval = clamp(Math.round(configData.clickInterval / 1.5), 20, 5000);
  if (cmd === 'slower') configData.clickInterval = clamp(Math.round(configData.clickInterval * 1.5), 20, 5000);
  saveConfig();
  clickerState.interval = configData.clickInterval;
  if (cmd === 'stop') {
    await helper.stopClicking();
    clickerState.running = false; clearInterval(clickPoll);
    applyIslandMode(); pushIslandState();
    return `Stopped after ${clickerState.clicks} clicks.`;
  }
  if (cmd === 'start' || clickerState.running) {
    const ok = await helper.startClicking(configData.clickInterval);
    if (ok !== 'ok') return "I couldn't start the auto-clicker on this PC.";
    if (cmd === 'start') clickerState.clicks = 0;
    clickerState.running = true;
    clearInterval(clickPoll);
    clickPoll = setInterval(async () => {
      const c = await helper.clicks();
      clickerState.clicks = c.clicks; clickerState.running = c.running;
      if (!c.running) clearInterval(clickPoll);
      pushIslandState();
    }, 500);
    // A running clicker needs a fresh start for a new speed.
    if (cmd !== 'start') { await helper.stopClicking(); await helper.startClicking(configData.clickInterval); }
    applyIslandMode(); pushIslandState();
    const cps = 1000 / configData.clickInterval;
    return cmd === 'start'
      ? `Auto-clicking where your pointer is, ${cps >= 1 ? `${cps.toFixed(cps < 10 ? 1 : 0)} times a second` : `every ${(configData.clickInterval / 1000).toFixed(1)} seconds`}. Press ${configData.clickHotkey.replace(/\+/g, ' ')} to stop.`
      : `Now every ${configData.clickInterval} milliseconds.`;
  }
  return `Auto-click speed set to every ${configData.clickInterval} milliseconds.`;
}

// ------------------------------------------------------------------ IPC

function broadcastSettings() {
  const payload = settingsPayload();
  send(settings, 'settings:data', payload);
  pushIslandState();
}
function settingsPayload() {
  return {
    ...configData, geminiKeyEnc: undefined, elevenKeyEnc: undefined, groqKeyEnc: undefined, hasGroq: !!getGroqKey(), hasEleven: !!getElevenKey(), hasKey: !!getKey(), activeHotkey: registeredHotkey,
    wakeStatus: !configData.wakeEnabled ? 'off' : wake ? 'listening' : (wakeError || 'starting'),
    voiceProblem, gaming: r3.gaming, game: r3.exe, helperProblem: helper.failed,
    dark: configData.theme === 'dark' || (configData.theme !== 'light' && nativeTheme.shouldUseDarkColors), platform: process.platform,
    version: app.getVersion(),
    update, updateProgress, lastCrash: lastCrash ? lastCrash.split('\n')[0].slice(0, 160) : '',
  };
}

// ------------------------------------------------------------------ Nebula Beam (PC ⇄ phone, PC ⇄ PC)

const beam = new Beam({
  name: () => os.hostname().replace(/\.local$/, '') || 'Nebula PC',
  type: process.platform === 'win32' ? 'windows' : 'linux',
  downloads: () => app.getPath('downloads'),
  maxMb: () => configData.beamMaxMb || 2048,
});
let beamState = { kind: 'idle' }; let beamOffer = null; let beamAsk = null;
function beamPush(st) {
  if (st) beamState = st;
  send(settings, 'app:beam', { state: beamState, devices: beam.list(), visible: !!configData.beamVisible });
  send(island, 'island:beam', beamState);
}
beam.on('devices', () => beamPush());
beam.on('log', (m) => log('beam', m));
beam.on('state', (st) => {
  beamPush(st);
  if (st.kind === 'received') {
    if (beamAsk) { beamAsk.abort(); beamAsk = null; }
    if (Notification.isSupported()) {
      const n = new Notification({ title: `Beam from ${st.from}`, body: st.text ? st.text.slice(0, 180) : `${st.count} file${st.count === 1 ? '' : 's'} saved to Downloads › Nebula Beam`, icon: iconPath() });
      n.on('click', () => { if (st.text) openApp('beam'); else if (st.saved && st.saved[0]) shell.showItemInFolder(st.saved[0]); }); n.show();
    }
    if (st.text) { try { require('electron').clipboard.writeText(st.text); } catch { /* */ } }
  }
});
beam.on('offer', async (o) => {
  beamOffer = o; beamPush({ kind: 'incoming', offer: o });
  const what = o.text ? `Text: “${o.text.slice(0, 200)}”` : `${o.items.length} item${o.items.length === 1 ? '' : 's'} · ${humanSize(o.total)}\n${o.items.slice(0, 5).map((i) => '• ' + i.name).join('\n')}${o.items.length > 5 ? `\n+${o.items.length - 5} more` : ''}`;
  beamAsk = new AbortController();
  const r = await dialog.showMessageBox({
    type: 'question', title: 'Nebula Beam', buttons: ['Accept', 'Decline'], defaultId: 0, cancelId: 1, noLink: true, signal: beamAsk.signal,
    message: `${o.from} wants to Beam you`, detail: `${what}\n\nCheck this code matches their screen: ${o.code.slice(0, 3)} ${o.code.slice(3)}`,
  }).catch(() => ({ response: 1 }));
  beamAsk = null;
  if (beamOffer === o) { beamOffer = null; beam.decide(r.response === 0); }
});
function humanSize(b) { return b >= 1 << 30 ? (b / 2 ** 30).toFixed(1) + ' GB' : b >= 1 << 20 ? (b / 2 ** 20).toFixed(1) + ' MB' : b >= 1024 ? Math.round(b / 1024) + ' KB' : b + ' B'; }
async function beamSend(id, files, text) {
  const d = beam.list().find((x) => x.id === id);
  if (!d) { beamPush({ kind: 'failed', reason: 'Recipient unavailable' }); return; }
  const total = files.reduce((a, f) => { try { return a + fs.statSync(f).size; } catch { return a; } }, 0);
  const r = await beam.send(d, files, text);
  beamPush(r.ok ? { kind: 'sent', to: d.name, count: files.length || 1 } : { kind: 'failed', reason: r.reason, to: d.name });
  log('beam', `${r.ok ? 'sent' : 'failed'} ${files.length} (${humanSize(total)}) → ${d.name}${r.ok ? '' : ': ' + r.reason}`);
  setTimeout(() => { if (beamState.kind === 'sent' || beamState.kind === 'failed') beamPush({ kind: 'idle' }); }, 6000);
}
function beamApplyVisible() { if (configData.beamVisible) beam.visible().catch((e) => log('beam', e.message)); else beam.hide(); }

function wireIpc() {
  ipcMain.handle('app:beam-open', async () => { await beam.scan(30).catch((e) => log('beam', e.message)); beamPush(); return true; });
  ipcMain.on('app:beam-files', async (_e, id) => {
    const r = await dialog.showOpenDialog(settings && !settings.isDestroyed() ? settings : undefined, { title: 'Choose what to Beam', properties: ['openFile', 'multiSelections'] });
    if (!r.canceled && r.filePaths.length) beamSend(id, r.filePaths, null);
  });
  ipcMain.on('app:beam-text', (_e, { id, text }) => { if (String(text || '').trim()) beamSend(id, [], String(text).slice(0, 20000)); });
  ipcMain.on('app:beam-decide', (_e, yes) => { if (beamOffer) { beamOffer = null; if (beamAsk) beamAsk.abort(); beam.decide(!!yes); } });
  ipcMain.on('app:beam-folder', () => { const d = path.join(app.getPath('downloads'), 'Nebula Beam'); fs.mkdirSync(d, { recursive: true }); shell.openPath(d); });
  ipcMain.on('app:beam-visible', (_e, on) => { config.set('beamVisible', !!on); beamApplyVisible(); beamPush(); });
  ipcMain.on('app:beam-max', (_e, mb) => { config.set('beamMaxMb', Math.max(10, Math.min(10240, Number(mb) || 2048))); });
  ipcMain.on('ear:audio', (_e, data) => onAudio(data instanceof Float32Array ? data : new Float32Array(data)));
  ipcMain.on('ear:need-port', () => connectEarPort());
  ipcMain.on('ear:error', (_e, msg) => { log('mic', msg); if (session.active) fail('I can’t reach the microphone. Check Windows microphone privacy settings.'); });

  ipcMain.on('island:interactive', (_e, on) => island && island.setIgnoreMouseEvents(!on, { forward: true }));
  ipcMain.on('island:talk', () => toggleSession('island'));
  ipcMain.on('island:ask', (_e, text) => { if (String(text || '').trim()) startSession('typed', String(text).trim()); });
  ipcMain.on('island:spoken', (_e, token) => finishTurn(token));
  ipcMain.on('island:close', () => endSession());
  ipcMain.on('island:clicker', (_e, cmd) => clicker(cmd));
  ipcMain.on('island:crosshair', () => showCrosshair(!(cross && !cross.isDestroyed())));
  ipcMain.on('settings:widgets-reset', () => { if (widgets) widgets.resetPositions(); });
  ipcMain.handle('mood:status', () => mood.status());
  ipcMain.on('mood:act', (_e, m) => {
    m = m || {};
    if (m.do === 'find') mood.find();
    else if (m.do === 'connect' && typeof m.id === 'string') mood.connect(m.id);
    else if (m.do === 'manual') mood.manual();
    else if (m.do === 'done') mood.done();
    else if (m.do === 'stop') mood.stop();
    else if (m.do === 'theme' && ['auto', 'waves', 'shards', 'arcs', 'glow', 'vinyl', 'dots'].includes(m.theme)) mood.theme(m.theme);
  });
  ipcMain.on('island:moodplay', () => { openApp('mood'); if (mood.ui.mode === 'idle') mood.find(); });
  ipcMain.on('widget:act', async (_e, m) => {
    m = m || {};
    if (m.do === 'voice') { if (session.active) endSession(); else startSession('widget'); }
    else if (m.do === 'ask' && typeof m.text === 'string' && m.text.trim()) startSession('typed', m.text.trim().slice(0, 2000));
    else if (m.do === 'media' && ['toggle', 'next', 'prev'].includes(m.what) && mediaSource()) {
      await mediaSource().mediaControl(m.what);
      if (m.what !== 'toggle') await mediaSource().mediaReset();
      setTimeout(pollMedia, 350);
    } else if (m.do === 'open' && ['chat', 'tasks', 'settings'].includes(m.view)) openApp(m.view);
  });
  ipcMain.on('island:media', async (_e, what) => {
    if (!['toggle', 'next', 'prev'].includes(what)) return;
    if (!mediaSource()) return;
    await mediaSource().mediaControl(what);
    if (what !== 'toggle') await mediaSource().mediaReset();
    setTimeout(pollMedia, 350);
  });
  ipcMain.on('island:cancel-timer', () => setTimer(0));
  ipcMain.on('island:focus', () => { if (island) island.focus(); });
  ipcMain.on('island:bot', (_e, a) => {
    const p = botPing; if (!a || !p) return;
    if (a.act === 'open') { botPingDone(); openWorkspace(p.taskId ? { taskId: p.taskId } : { botId: p.botId }); return; }
    if (a.act === 'dismiss') { botPingDone(); return; }
    if ((a.act === 'answer') && p.taskId) {
      try { workspace.answer(p.taskId, [String(a.choice || '')]); } catch (e) { log('ws', e.message); }
      botPingDone();
    }
  });
  ipcMain.on('open:url', (_e, url) => { if (/^https?:\/\//.test(url)) shell.openExternal(url); });
  ipcMain.on('open:settings', openSettings);
  ipcMain.on('open:app', (_e, view) => openApp(view));
  ipcMain.on('open:workspace', () => openWorkspace());

  // ---- the app window (Chat · Tasks · Files)
  ipcMain.handle('app:init', () => ({ data: store.snapshot(), activity: agent.activity, settings: settingsPayload() }));
  ipcMain.handle('app:send', async (_e, { conversationId, text }) => {
    const cid = conversationId && store.conversation(conversationId) ? conversationId : store.newConversation().id;
    agent.submit(cid, String(text || '').trim()).catch((e) => log('submit', e));
    return cid;
  });
  ipcMain.handle('app:new-chat', () => store.newConversation().id);
  ipcMain.on('app:answer', (_e, { taskId, choices }) => { agent.answer(taskId, choices).catch((e) => log('answer', e)); });
  ipcMain.on('app:cancel', (_e, taskId) => agent.cancel(taskId));
  ipcMain.on('app:stop', (_e, cid) => agent.stop(cid));
  ipcMain.on('app:delete-task', (_e, id) => store.deleteTask(id));
  ipcMain.on('app:delete-chat', (_e, id) => store.deleteConversation(id));
  ipcMain.on('app:delete-file', (_e, id) => store.deleteFile(id));
  ipcMain.on('app:open-file', (_e, id) => { const f = store.file(id); if (f) shell.openPath(f.path).then((err) => err && log('open', err)); });
  ipcMain.on('app:show-file', (_e, id) => { const f = store.file(id); if (f) shell.showItemInFolder(f.path); });
  ipcMain.on('app:files-folder', () => shell.openPath(store.filesDir));
  ipcMain.on('app:mic', (_e, cid) => { if (cid && store.conversation(cid)) voiceConv = cid; startSession('app'); });

  ipcMain.handle('settings:get', () => settingsPayload());
  ipcMain.handle('settings:set', (_e, patch) => {
    const before = { ...configData };
    for (const [k, v] of Object.entries(patch || {})) {
      if (k === 'geminiKey') setKey(v);
      else if (k === 'elevenKey') { const e = cleanKey(v); configData.elevenKeyEnc = e ? encrypt(e) : ''; }
      else if (k === 'groqKey') { const e = cleanKey(v); configData.groqKeyEnc = e ? encrypt(e) : ''; }
      else if (k in DEFAULTS && k !== 'geminiKeyEnc' && k !== 'elevenKeyEnc' && k !== 'groqKeyEnc') configData[k] = v;
    }
    saveConfig();
    if (before.sensitivity !== configData.sensitivity || before.wakeEnabled !== configData.wakeEnabled) { initWake(); updateEar(); }
    if (before.hotkey !== configData.hotkey || before.clickHotkey !== configData.clickHotkey) registerHotkeys();
    if (['islandScale', 'islandX', 'islandY'].some((k) => before[k] !== configData[k])) {
      repositionWindows();
      // Show the island while its size is being adjusted.
      if (island) island.showInactive();
      clearTimeout(ipcMain.__hideIsland);
      ipcMain.__hideIsland = setTimeout(applyIslandMode, 2500);
    }
    if (before.r3cket !== configData.r3cket || before.r3cketQuiet !== configData.r3cketQuiet) { if (configData.r3cket) helper.start(); pollForeground(); applyIslandMode(); }
    if (before.theme !== configData.theme && settings && !settings.isDestroyed()) {
      const dark = configData.theme === 'dark' || (configData.theme !== 'light' && nativeTheme.shouldUseDarkColors);
      try { settings.setTitleBarOverlay({ color: '#00000000', symbolColor: dark ? '#F3EFEA' : '#262422', height: 46 }); } catch { /* */ }
    }
    if (before.clickInterval !== configData.clickInterval && clickerState.running) clicker('speed');
    if (before.startWithWindows !== configData.startWithWindows) applyLoginItem();
    if (before.islandMode !== configData.islandMode) applyIslandMode();
    if (widgets && (JSON.stringify(before.widgets) !== JSON.stringify(configData.widgets) || before.widgetsOnTop !== configData.widgetsOnTop)) { widgets.sync(); pushWidgets(); }
    if (before.islandMusic !== configData.islandMusic) { if (configData.islandMusic === false) nowPlaying = null; pollMedia(); pushIslandState(); applyIslandMode(); }
    if (JSON.stringify(before.sportsTeams) !== JSON.stringify(configData.sportsTeams) || before.sportsOn !== configData.sportsOn) sports.refresh();
    refreshTrayMenu();
    broadcastSettings();
    return settingsPayload();
  });
  ipcMain.handle('settings:test', (_e, key) => brain.test(key));
  // The voices on the user's own ElevenLabs account.
  ipcMain.handle('settings:eleven-voices', async () => {
    const key = getElevenKey(); if (!key) return { error: 'Add your ElevenLabs key first.' };
    try {
      const r = await fetch('https://api.elevenlabs.io/v1/voices', { headers: { 'xi-api-key': key }, signal: AbortSignal.timeout(15000) });
      if (!r.ok) return { error: r.status === 401 ? "ElevenLabs didn't accept the key." : `ElevenLabs error ${r.status}.` };
      const j = await r.json();
      return { voices: (j.voices || []).map((v) => ({ id: v.voice_id, name: String(v.name || '').split(' - ')[0] })).filter((v) => v.id) };
    } catch (e) { return { error: "Couldn't reach ElevenLabs." }; }
  });
  // Voice preview in Settings: natural voice clips, or tell the page to use the Windows voice.
  ipcMain.handle('settings:voice-test', async () => {
    const line = "Hey, I'm Nebula. This is how I'll sound when we talk.";
    if (configData.voiceEngine === 'system') return { clips: [], text: line };
    if (!getKey() && !getElevenKey()) return { clips: [], text: line, problem: 'Add your ElevenLabs key (or Gemini key) first.' };
    const clips = [];
    try { await brain.speak(line, (buf) => { clips.push(buf.toString('base64')); }); return { clips, text: line }; }
    catch (e) { voiceProblem = e.spoken || e.message; return { clips: [], text: line, problem: voiceProblem }; }
  });
  // ---- name coach
  ipcMain.handle('settings:name-take', async (_e, wav) => {
    try { return { text: (await brain.transcribe(Buffer.from(wav), { prompt: '', mime: 'audio/webm', file: 'name.webm' })).replace(/^my name is\s+/i, '').replace(/[.!?,]+$/g, '').trim() }; }
    catch (e) { return { error: e.spoken || e.message }; }
  });
  ipcMain.handle('settings:name-suggest', async (_e, { name, heard }) => {
    try { const list = await brain.nameSpellings(name, heard); return list.length ? list : [name]; } catch { return [name]; }
  });
  ipcMain.handle('settings:say', async (_e, text) => {
    if (configData.voiceEngine === 'system' || (!getKey() && !getElevenKey())) return { clips: [], text };
    const clips = [];
    try { await brain.speak(text, (buf) => { clips.push(buf.toString('base64')); }); return { clips, text }; } catch (e) { return { clips: [], text, problem: e.spoken || e.message }; }
  });
  ipcMain.handle('settings:foreground', async () => (process.platform === 'win32' ? helper.foreground() : { exe: '', fullscreen: false }));
  ipcMain.handle('sports:leagues', () => LEAGUES);
  ipcMain.on('support:report', (_e, r) => {
    const crash = r && r.crash ? lastCrash : '';
    shell.openExternal(support.issueUrl(app.getVersion(), crash ? `Crash: ${crash.split('\n')[0].slice(0, 120)}` : (r && r.what) || 'Problem: (describe what went wrong)', crash || (r && r.detail) || ''));
    if (crash) lastCrash = '';
    broadcastSettings();
  });
  ipcMain.on('support:update', (_e, act) => {
    if (!update) return;
    if (act === 'open') installUpdate().catch((e) => { updateProgress = { error: e.message }; broadcastSettings(); shell.openExternal(update.url); });
    if (act === 'skip') config.set('skipUpdate', update.version);
    if (act === 'skip' || act === 'later') update = null;
    broadcastSettings();
  });
  ipcMain.handle('support:check', async () => { await updateCheck(); return update ? update.version : null; });
  ipcMain.on('support:dismissCrash', () => { lastCrash = ''; broadcastSettings(); });
  ipcMain.handle('sports:teams', async (_e, path) => { try { return await sportsTeamList(path); } catch (e) { return { error: e.message }; } });
  ipcMain.on('sports:demo', (_e, kind) => sports.demo(kind));
  ipcMain.on('settings:preview', () => {
    startSession('preview');
  });
}

// ------------------------------------------------------------------ app lifecycle

app.on('second-instance', () => openApp());

app.whenReady().then(() => {
  loadConfig();
  // Allow the mic for our own windows only.
  const { session: electronSession } = require('electron');
  electronSession.defaultSession.setPermissionRequestHandler((wc, permission, cb) => cb(permission === 'media'));
  electronSession.defaultSession.setPermissionCheckHandler((wc, permission) => permission === 'media');

  initAgent();
  wireIpc();
  wireWorkspace();
  nativeTheme.on('updated', () => broadcastSettings());
  createIsland(); // the glow window is created only when Nebula wakes
  widgets = new Widgets({ asset, webPrefs: baseWebPrefs, config: () => configData, save: (patch) => { Object.assign(configData, patch); saveConfig(); } });
  widgets.sync();
  setInterval(pushWidgets, 3000); // tasks finishing, the clock rolling over — sent only when something changed
  createEar();
  createTray();
  registerHotkeys();
  applyLoginItem();
  initWake();
  sports.start();
  setTimeout(pollMedia, 6000);
  setTimeout(beamApplyVisible, 4000);
  // Is there a newer Nebula? On launch and every 12 hours; one notification per version.
  updateCheck = async () => {
    lastUpdateCheck = Date.now();
    try {
      const u = await support.checkUpdate(app.getVersion());
      update = u && u.version !== configData.skipUpdate ? u : null;
      if (update && notifiedUpdate !== update.version && Notification.isSupported()) {
        notifiedUpdate = update.version;
        const n = new Notification({ title: 'A Nebula update is ready', body: `Version ${update.version} — recommended, but you can skip it.` });
        n.on('click', () => openApp()); n.show();
      }
      broadcastSettings();
    } catch (e) { log('update check', e.message); }
  };
  // Nebula lives in the tray for days, so look often (it's one tiny file), and again whenever you open a window.
  setTimeout(updateCheck, 20000); setInterval(updateCheck, 30 * 60000);
  // Crashed last time? Offer to report it.
  try { const f = path.join(app.getPath('userData'), 'last-crash.txt'); if (fs.existsSync(f)) { lastCrash = fs.readFileSync(f, 'utf8'); fs.unlinkSync(f); } } catch { /* */ }
  ear.webContents.on('did-finish-load', () => { earRunning = false; connectEarPort(); updateEar(); });

  screen.on('display-metrics-changed', repositionWindows);
  screen.on('display-added', repositionWindows);
  screen.on('display-removed', repositionWindows);

  if (!process.argv.includes('--hidden')) openApp(getKey() ? undefined : 'settings');

  // R3cket: watch for games (and warm up the helper so the first auto-click is instant).
  if (process.platform === 'win32') {
    // Light on the laptop: the helper only starts when R3cket is on, and checks the front app every 3 s.
    // Start the helper a little after launch so Nebula opens fast.
    setTimeout(() => { if (configData.r3cket) helper.start().then((ok) => { if (!ok) log('helper', helper.failed); }); }, 15000);
    setInterval(() => { if (configData.r3cket) pollForeground().catch(() => {}); }, 3000);
  }
});

app.on('window-all-closed', (e) => e.preventDefault()); // keep running in the tray
app.on('before-quit', () => { quitting = true; });
app.on('will-quit', () => { quitting = true; globalShortcut.unregisterAll(); try { beam.close(); } catch { /* */ } try { if (ears) ears.kill(); } catch { /* */ } helper.stopClicking().finally(() => helper.stop()); try { workspace.close(); workspace.flush(); } catch { /* */ } });
