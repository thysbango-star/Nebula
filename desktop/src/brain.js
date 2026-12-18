'use strict';
// Nebula's brain for Windows: desktop commands handled instantly, everything else goes to Google's Gemini —
// chat and tools (through Gemini's OpenAI-compatible endpoint), web search with Google grounding, vision,
// hearing (speech-to-text) and Nebula's natural voice. Mirrors the Android AiClient.

const { shell } = require('electron');
const { spawn } = require('child_process');

const BASE = 'https://generativelanguage.googleapis.com/v1beta/openai';
// Groq: text-only backup (production model on console.groq.com/docs/models, Dec 2026).
const GROQ_BASE = 'https://api.groq.com/openai/v1';
const GROQ_MODEL = 'openai/gpt-oss-120b';
const NATIVE = 'https://generativelanguage.googleapis.com/v1beta/models/';
const DEFAULT_MODEL = 'gemini-3.8-flash';
const TTS_MODEL = 'gemini-3.8-flash-tts';
const GEMINI_VOICES = ['Charon', 'Puck', 'Kore', 'Aoede', 'Fenrir', 'Leda', 'Orus', 'Zephyr'];
const MAX_TURNS = 12;

class ApiError extends Error {
  constructor(code, msg, raw) { super(msg); this.code = code; this.raw = raw || ''; }
}
class SpokenError extends Error {
  constructor(spoken, detail) { super(spoken); this.spoken = spoken; this.detail = detail; }
}

class Brain {
  /** @param {{get:Function,set:Function}} config  @param {Function} getKey */
  constructor(config, getKey, getElevenKey = () => '', getGroqKey = () => '') {
    this.config = config;
    this.getKey = getKey;
    this.getElevenKey = getElevenKey;
    this.getGroqKey = getGroqKey;
    this.history = [];
  }

  // ------------------------------------------------------------ agent (tools)

  /** One tool-calling turn for the task engine. Returns the assistant message ({content, tool_calls, sources}). */
  async agentChat(messages, tools, onWait = () => {}, opts = {}) {
    const key = this.getKey();
    if (!key) throw new SpokenError('I need my AI key first. Open Settings and paste your Gemini key.');
    const model = DEFAULT_MODEL;
    let waits = 0;
    for (;;) {
      const body = tools && tools.length ? { model, messages, tools, tool_choice: 'auto', temperature: 0.3 } : { model, messages, temperature: opts.temperature ?? 0.3, max_tokens: opts.maxTokens || 2048 };
      if (opts.json && !(tools && tools.length)) body.response_format = { type: 'json_object' };
      try {
        const json = await this.request('POST', '/chat/completions', this.getKey(), JSON.stringify(body));
        const m = json?.choices?.[0]?.message;
        if (!m) throw new SpokenError('The AI returned an empty answer.');
        return { content: m.content || '', tool_calls: m.tool_calls || [], sources: sourcesFrom(m) };
      } catch (e) {
        if (e instanceof ApiError && e.code === 429 && waits < 1 && !/quota|billing|credit/i.test(e.message)) {
          const s = 3;
          onWait('One moment…'); waits++;
          await new Promise((r) => setTimeout(r, s * 1000)); continue;
        }
        // Groq steps in for text (understanding, documents) when Gemini can't answer. Never for Nebula's voice.
        const groq = this.getGroqKey();
        if (groq) {
          try {
            const gb = { ...body, model: GROQ_MODEL }; delete gb.response_format;
            const json = await this.fetchJson(GROQ_BASE + '/chat/completions', { method: 'POST', headers: { Authorization: `Bearer ${groq}`, 'Content-Type': 'application/json' }, body: JSON.stringify(gb) });
            const m = json?.choices?.[0]?.message;
            if (m) return { content: m.content || '', tool_calls: m.tool_calls || [], sources: [] };
          } catch { /* fall through to the original problem */ }
        }
        throw toSpoken(e);
      }
    }
  }

  /** Asks a vision model about a screenshot (JPEG base64). */
  async vision(question, jpegB64) {
    let last;
    for (const model of [DEFAULT_MODEL]) {
      try {
        const json = await this.request('POST', '/chat/completions', this.getKey(), JSON.stringify({
          model, temperature: 0.1,
          messages: [{ role: 'user', content: [
            { type: 'text', text: `This is a screenshot of the user's Windows PC. Answer precisely and briefly. Question: ${question}` },
            { type: 'image_url', image_url: { url: `data:image/jpeg;base64,${jpegB64}` } }] }],
        }));
        return String(json?.choices?.[0]?.message?.content || '').replace(/<think>[\s\S]*?<\/think>/g, '').trim();
      } catch (e) { last = e; }
    }
    throw toSpoken(last);
  }

  /** Name coach: spellings that make the voice say a name the way the user does. */
  async nameSpellings(name, heard) {
    const json = await this.request('POST', '/chat/completions', this.getKey(), JSON.stringify({
      model: DEFAULT_MODEL, temperature: 0.4,
      messages: [
        { role: 'system', content: 'You help a text-to-speech voice pronounce a person\'s name correctly. Reply with JSON only: {"spellings":[...]} with 4 different phonetic respellings in plain English letters, most likely first.' },
        { role: 'user', content: `The name is written "${name}". When the person said it 5 times, speech recognition heard: ${heard.map((h) => `"${h}"`).join(', ')}. Give respellings an English voice would read aloud the way the person says it.` },
      ],
    }));
    const text = String(json?.choices?.[0]?.message?.content || '');
    try { const list = JSON.parse((/\{[\s\S]*\}/.exec(text) || ['{}'])[0]).spellings || []; return [...new Set(list.map(String).filter((x) => x && x.length < 40))].slice(0, 4); }
    catch { return [name]; }
  }

  /** Web search with Google (Gemini grounding): {text, sources}. */
  async search(query) {
    const key = this.getKey();
    try {
      const r = await this.chat(key, DEFAULT_MODEL,
        [{ role: 'user', content: `Search the web and report the key facts with numbers and dates: ${query}` }], true);
      return { text: r.text, sources: r.sources };
    } catch (e) { return { text: `Search failed: ${e.spoken || e.message}`, sources: [] }; }
  }

  resetConversation() { this.history = []; }

  // ------------------------------------------------------------ public

  /** Returns {text, sources, action?} where action can be {type:'timer', seconds}. */
  async respond(input) {
    const local = this.handleLocal(input);
    if (local) return local;

    const key = this.getKey();
    if (!key) return { text: "I need my AI key first. Open Nebula settings and paste your Gemini key.", sources: [] };

    const turn = { role: 'user', content: input };
    this.history.push(turn);
    try {
      const r = await this.call(key, DEFAULT_MODEL, this.history);
      if (!r.text) { this.history.pop(); return { text: "I don't have a good answer for that one.", sources: [] }; }
      this.history.push({ role: 'assistant', content: r.text });
      while (this.history.length > MAX_TURNS) this.history.shift();
      return r;
    } catch (e) {
      this.history = this.history.filter((t) => t !== turn);
      return { text: e.spoken || 'Something went wrong talking to my AI brain.', sources: [] };
    }
  }

  /** Settings "Test" button. */
  async test(rawKey) {
    const key = cleanKey(rawKey || this.getKey());
    if (key.length < 20) return `That doesn't look like a full key (${key.length} characters).`;
    try {
      const r = await this.chat(key, DEFAULT_MODEL, [{ role: 'user', content: 'Say hello in five words.' }], false);
      return `Connected to Gemini (${DEFAULT_MODEL}). Web search with Google: on.\nNebula says: ${r.text}`;
    } catch (e) {
      e = toSpoken(e);
      return (e.spoken || 'Something went wrong.') + (e.detail ? `\n\nGemini says: ${e.detail}` : '') +
        `\n(Key starts with “${key.slice(0, 4)}…”)`;
    }
  }

  /** Speech-to-text with Gemini: an audio buffer (16 kHz WAV, or a short WebM clip) → text. */
  async transcribe(wav, { prompt, mime = 'audio/wav' } = {}) {
    const key = this.getKey();
    if (!key) throw new SpokenError("I need my AI key first. Open Nebula settings and paste your Gemini key.");
    // Name coach: tell it how the user spells their name.
    const hint = prompt === undefined ? (this.config.get('userName') ? ` The speaker's name is ${this.config.get('userName')}; spell it that way.` : '') : '';
    const json = await this.native(`${DEFAULT_MODEL}:generateContent`, key, {
      contents: [{ role: 'user', parts: [
        { text: `Transcribe exactly what is said in this recording, in the language spoken. Reply with only the words, no quotes or notes. If nobody speaks, reply with nothing.${hint}` },
        { inline_data: { mime_type: String(mime).split(';')[0], data: Buffer.from(wav).toString('base64') } },
      ] }],
      generationConfig: { temperature: 0 },
    }).catch((e) => { throw toSpoken(e); });
    const parts = json?.candidates?.[0]?.content?.parts || [];
    return parts.map((p) => p.text || '').join('').trim().replace(/^"|"$/g, '');
  }

  /**
   * Nebula's natural voice (Gemini). Returns WAV buffers (one per sentence group),
   * calling onChunk as each arrives so playback can start straight away.
   */
  async speak(text, onChunk, opts = {}) {
    // ElevenLabs is Nebula's voice when its key is set (call bots keep their own Gemini voices); Gemini's voice is the backup.
    if (!opts.voice && this.config.get('voiceEngine') !== 'gemini' && this.getElevenKey()) {
      try { return await this.speakEleven(text, onChunk); } catch (e) { if (!this.getKey()) throw e; }
    }
    const key = this.getKey();
    if (!key) throw new SpokenError('Add your Gemini key first.');
    const tone = opts.tone ? String(opts.tone).replace(/[^a-z -]/gi, '').slice(0, 24) : '';
    const parts = chunkText(text, 420);
    const wanted = opts.voice || this.config.get('geminiVoice') || 'Charon';
    const voiceName = GEMINI_VOICES.find((v) => v.toLowerCase() === String(wanted).toLowerCase()) || 'Charon';
    const fetchOne = async (input) => {
      const say = `Say this ${tone ? `in a ${tone} tone` : 'warmly and naturally'}, like a friendly person talking, not reading: ${input}`;
      let json;
      try {
        json = await this.native(`${TTS_MODEL}:generateContent`, this.getKey(), {
          contents: [{ parts: [{ text: say }] }],
          generationConfig: { responseModalities: ['AUDIO'], speechConfig: { voiceConfig: { prebuiltVoiceConfig: { voiceName } } } },
        });
      } catch (e) {
        if (e instanceof ApiError && e.code === 429) throw new SpokenError('Voice limit reached for now.');
        if (e instanceof ApiError && (e.code === 400 || e.code === 401 || e.code === 403)) throw new SpokenError('The voice service rejected the Gemini key.', e.message);
        throw toSpoken(e);
      }
      const data = json?.candidates?.[0]?.content?.parts?.find((p) => p.inlineData || p.inline_data);
      const inline = data && (data.inlineData || data.inline_data);
      if (!inline) throw new SpokenError('The voice came back empty.');
      const rate = +((/rate=(\d+)/.exec(inline.mimeType || inline.mime_type || '') || [])[1]) || 24000;
      return wavFromPcm(Buffer.from(inline.data, 'base64'), rate);
    };
    // Fetch the next piece while the current one is being handed over.
    let next = fetchOne(parts[0]);
    for (let i = 0; i < parts.length; i++) {
      const buf = await next;
      if (i + 1 < parts.length) next = fetchOne(parts[i + 1]).catch((e) => e);
      if (buf instanceof Error) { if (i === 0) throw buf; return; }
      if (onChunk(buf, i === parts.length - 1) === false) return;
    }
  }

  /** ElevenLabs: clean, sophisticated voices. Raw 24 kHz PCM per sentence group, wrapped as WAV for the island. */
  async speakEleven(text, onChunk) {
    const key = this.getElevenKey();
    const voice = this.config.get('elevenVoice') || '21m00Tcm4TdlvDq8ikWAM';
    const model = this.config.get('elevenFast') ? 'eleven_flash_v2_5' : 'eleven_multilingual_v2';
    const parts = chunkText(text, 420);
    const fetchOne = async (input) => {
      let res;
      try {
        res = await fetch(`https://api.elevenlabs.io/v1/text-to-speech/${encodeURIComponent(voice)}?output_format=pcm_24000`, {
          method: 'POST', signal: AbortSignal.timeout(30000),
          headers: { 'xi-api-key': key, 'Content-Type': 'application/json' },
          body: JSON.stringify({ text: input, model_id: model, voice_settings: { stability: 0.5, similarity_boost: 0.8, style: 0.15, use_speaker_boost: true } }),
        });
      } catch { throw new SpokenError("I couldn't reach ElevenLabs."); }
      if (res.status === 401) throw new SpokenError("ElevenLabs didn't accept the key.");
      if (res.status === 429) throw new SpokenError('ElevenLabs limit reached for now.');
      if (!res.ok) throw new SpokenError(`ElevenLabs error ${res.status}.`);
      return wavFromPcm(Buffer.from(await res.arrayBuffer()), 24000);
    };
    let next = fetchOne(parts[0]);
    for (let i = 0; i < parts.length; i++) {
      const buf = await next;
      if (i + 1 < parts.length) next = fetchOne(parts[i + 1]).catch((e) => e);
      if (buf instanceof Error) { if (i === 0) throw buf; return; }
      if (onChunk(buf, i === parts.length - 1) === false) return;
    }
  }

  // ------------------------------------------------------------ desktop commands

  handleLocal(input) {
    const q = input.toLowerCase().trim().replace(/[?.!]+$/, '');
    if (!q) return { text: "I didn't catch that.", sources: [] };

    if (/^(what('s| is) the time|what time is it|tell me the time)( now| right now)?$/.test(q)) {
      return { text: `It's ${new Date().toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' })}.`, sources: [] };
    }
    if (/^(what('s| is) (the date|today('s date)?)|what day is it( today)?)$/.test(q)) {
      return { text: `It's ${new Date().toLocaleDateString([], { weekday: 'long', day: 'numeric', month: 'long' })}.`, sources: [] };
    }
    if (q.includes('timer') && (/\b(set|start)\b/.test(q) || q.startsWith('timer'))) {
      const seconds = parseDuration(q);
      if (seconds <= 0) return { text: 'How long? Try “set a timer for 5 minutes”.', sources: [] };
      return { text: `Timer set for ${describe(seconds)}. It's in the island.`, sources: [], action: { type: 'timer', seconds } };
    }
    if (/^(cancel|stop) (the )?timer/.test(q)) {
      return { text: 'Timer cancelled.', sources: [], action: { type: 'timer', seconds: 0 } };
    }
    // R3cket auto-clicker (clicks wherever the mouse pointer is).
    if (/\b(auto ?-?click(er|ing)?|auto ?tap|clicking)\b/.test(q)) {
      const ms = q.match(/(\d{2,4})\s*(ms|milliseconds?)/);
      const cps = q.match(/(\d+(?:\.\d+)?)\s*(times a second|per second|clicks? a second|cps)/);
      const interval = ms ? +ms[1] : cps ? Math.round(1000 / Math.max(0.2, +cps[1])) : 0;
      if (/\b(stop|end|pause|cancel|turn off|disable)\b/.test(q)) return { text: 'Stopped clicking.', sources: [], action: { type: 'clicker', cmd: 'stop' } };
      if (/\b(faster|speed up)\b/.test(q)) return { text: 'Faster.', sources: [], action: { type: 'clicker', cmd: 'faster' } };
      if (/\b(slower|slow down)\b/.test(q)) return { text: 'Slower.', sources: [], action: { type: 'clicker', cmd: 'slower' } };
      return { text: 'Auto-clicking where your pointer is. Press the auto-click shortcut or say stop clicking to stop.', sources: [],
        action: { type: 'clicker', cmd: 'start', interval } };
    }
    const open = q.match(/^(open|launch|start|go to)\s+(.+)$/);
    // Only a bare "open Spotify". "Open Spotify and play a song" is a task for the AI.
    if (open && open[2].split(/\s+/).length <= 3 && !/\b(and|then|to|play|search|find|send|with|for|show|check)\b|,/.test(open[2])) {
      return this.open(open[2].replace(/^the\s+/, '').replace(/\s+app$/, '').trim());
    }
    return null;
  }

  open(name) {
    const apps = {
      calculator: 'calc', notepad: 'notepad', paint: 'mspaint', 'file explorer': 'explorer', explorer: 'explorer',
      files: 'explorer', settings: 'ms-settings:', 'task manager': 'taskmgr', terminal: 'wt', 'command prompt': 'cmd',
      spotify: 'spotify:', mail: 'outlookmail:', outlook: 'outlook', camera: 'microsoft.windows.camera:',
      store: 'ms-windows-store:', 'microsoft store': 'ms-windows-store:', word: 'winword', excel: 'excel',
      powerpoint: 'powerpnt', edge: 'microsoft-edge:', chrome: 'chrome', whatsapp: 'whatsapp:', discord: 'discord:',
      steam: 'steam:', teams: 'msteams:', photos: 'ms-photos:', clock: 'ms-clock:', calendar: 'outlookcal:',
    };
    const sites = {
      youtube: 'https://youtube.com', gmail: 'https://mail.google.com', google: 'https://google.com',
      netflix: 'https://netflix.com', github: 'https://github.com', maps: 'https://maps.google.com',
      'google maps': 'https://maps.google.com', twitter: 'https://x.com', x: 'https://x.com',
      instagram: 'https://instagram.com', facebook: 'https://facebook.com', reddit: 'https://reddit.com',
      chatgpt: 'https://chatgpt.com', groq: 'https://console.groq.com', drive: 'https://drive.google.com',
    };
    const pretty = name.replace(/\b\w/g, (c) => c.toUpperCase());
    if (sites[name]) { shell.openExternal(sites[name]); return { text: `Opening ${pretty}.`, sources: [], close: true }; }
    if (/^[\w-]+(\.[\w-]+)+(\/.*)?$/.test(name)) {
      shell.openExternal(`https://${name}`);
      return { text: `Opening ${name}.`, sources: [], close: true };
    }
    const target = apps[name] || name.replace(/[^\w .:-]/g, '');
    try {
      const child = spawn('cmd', ['/c', 'start', '""', target], { detached: true, windowsHide: true, stdio: 'ignore' });
      child.unref();
      return { text: `Opening ${pretty}.`, sources: [], close: true };
    } catch {
      return { text: `I couldn't open ${pretty}.`, sources: [] };
    }
  }

  // ------------------------------------------------------------ Gemini chat

  async call(key, model, history) {
    try { return await this.callWithSearchFallback(key, model, history); } catch (e) { throw toSpoken(e); }
  }

  async callWithSearchFallback(key, model, history) {
    if (this.config.get('noSearchModel') === 'off') return this.chat(key, model, history, false);
    try {
      return await this.chat(key, model, history, true);
    } catch (e) {
      // Google Search grounding unavailable on this key: answer without it rather than fail.
      if (!(e instanceof ApiError) || ![400, 403].includes(e.code)) throw e;
      return this.chat(key, model, history, false);
    }
  }

  /** One answer. With search, Gemini can ground it with Google Search and returns real sources. */
  async chat(key, model, history, search) {
    if (search) {
      const json = await this.native(`${model}:generateContent`, key, {
        systemInstruction: { parts: [{ text: systemPrompt(true) }] },
        contents: history.map((t) => ({ role: t.role === 'assistant' ? 'model' : 'user', parts: [{ text: String(t.content || '') }] })),
        tools: [{ google_search: {} }],
        generationConfig: { temperature: 0.6 },
      });
      const c = json?.candidates?.[0];
      const text = (c?.content?.parts || []).map((p) => p.text || '').join('');
      if (!text) throw new SpokenError("I can't help with that one.");
      const sources = [];
      for (const g of c?.groundingMetadata?.groundingChunks || []) {
        const w = g.web; if (w && /^https?:/.test(w.uri || '') && !sources.some((s) => s.url === w.uri)) sources.push({ title: w.title || 'Source', url: w.uri });
      }
      return { text: cleanForSpeech(text), sources: sources.slice(0, 3) };
    }
    const json = await this.request('POST', '/chat/completions', key, JSON.stringify({
      model, messages: [{ role: 'system', content: systemPrompt(false) }, ...history], temperature: 0.6, max_tokens: 1024,
    }));
    const message = json?.choices?.[0]?.message;
    if (!message) throw new SpokenError("I can't help with that one.");
    return { text: cleanForSpeech(message.content || ''), sources: [] };
  }

  async request(method, path, key, body) {
    const headers = { Authorization: `Bearer ${key}`, Accept: 'application/json' };
    if (typeof body === 'string') headers['Content-Type'] = 'application/json';
    return this.fetchJson(BASE + path, { method, headers, body });
  }

  /** Gemini's own API (search grounding, hearing, voice). */
  async native(path, key, body) {
    return this.fetchJson(NATIVE + path, { method: 'POST', headers: { 'x-goog-api-key': key, 'Content-Type': 'application/json' }, body: JSON.stringify(body) });
  }

  async fetchJson(url, init) {
    let res;
    try { res = await fetch(url, { ...init, signal: AbortSignal.timeout(45000) }); } catch (e) {
      if (e.name === 'TimeoutError') throw new SpokenError('That took too long. Try asking again.');
      throw new SpokenError("I couldn't connect to my AI brain. Check your internet connection.", e.message);
    }
    const text = await res.text();
    if (res.ok) return JSON.parse(text);
    let msg = `HTTP ${res.status}`;
    try { const j = JSON.parse(text); msg = (Array.isArray(j) ? j[0] : j).error.message || msg; } catch { /* keep */ }
    throw new ApiError(res.status, msg, text);
  }
}

// ------------------------------------------------------------ helpers

function isModelGone(e) {
  const t = `${e.message} ${(e.raw || '').slice(0, 600)}`.toLowerCase();
  return e.code === 404 || t.includes('decommissioned') || t.includes('model_not_found') ||
    (t.includes('model') && (t.includes('does not exist') || t.includes('not found') || t.includes('no longer')));
}

function toSpoken(e) {
  if (e instanceof SpokenError) return e;
  if (!(e instanceof ApiError)) return new SpokenError('Something went wrong talking to my AI brain.', e && e.message);
  const t = e.message.toLowerCase();
  const detail = `${e.message} (HTTP ${e.code})`;
  if (e.code === 401 || t.includes('api key')) return new SpokenError("My Gemini key isn't working. Check it in Nebula settings.", detail);
  if (e.code === 403) return new SpokenError("My Gemini key doesn't have access to that.", detail);
  if (e.code === 413 || t.includes('too large')) return new SpokenError('That was too long for me. Try a shorter question.', detail);
  if (e.code === 429) return new SpokenError("Sorry, I couldn't get through just now. Give it another go in a moment.", detail);
  if (isModelGone(e)) return new SpokenError("That AI model isn't available.", detail);
  if (e.code >= 500) return new SpokenError("Sorry, I couldn't get through just now. Give it another go in a moment.", detail);
  return new SpokenError(`My AI brain returned an error (${e.code}).`, detail);
}

function sourcesFrom(message) {
  const out = [];
  const add = (arr) => (arr || []).forEach((o) => {
    if (o && typeof o.url === 'string' && o.url.startsWith('http') && !out.some((s) => s.url === o.url)) {
      let title = o.title;
      if (!title) { try { title = new URL(o.url).hostname.replace(/^www\./, ''); } catch { title = 'Source'; } }
      out.push({ title, url: o.url });
    }
  });
  for (const t of message.executed_tools || []) {
    const sr = t.search_results;
    if (Array.isArray(sr)) add(sr); else if (sr && Array.isArray(sr.results)) add(sr.results);
    add(t.browser_results);
  }
  return out.slice(0, 3);
}

/** Gemini speech is raw 16-bit PCM; wrap it as WAV for the island's player. */
function wavFromPcm(pcm, rate) {
  const h = Buffer.alloc(44);
  h.write('RIFF', 0); h.writeUInt32LE(36 + pcm.length, 4); h.write('WAVE', 8); h.write('fmt ', 12);
  h.writeUInt32LE(16, 16); h.writeUInt16LE(1, 20); h.writeUInt16LE(1, 22); h.writeUInt32LE(rate, 24);
  h.writeUInt32LE(rate * 2, 28); h.writeUInt16LE(2, 32); h.writeUInt16LE(16, 34); h.write('data', 36); h.writeUInt32LE(pcm.length, 40);
  return Buffer.concat([h, pcm]);
}

/** How Nebula talks out loud (same as the phone's Coin.VOICE). */
const VOICE_STYLE = `How you talk (this is a live voice conversation):
You're on a live voice call, so talk like a friendly, capable person on the phone, not like a document being read out.
- Keep it short. One to three sentences per turn, then let the user talk. Never deliver a speech.
- Ask one question at a time, and wait for the answer before the next one.
- Use everyday words and contractions: "you're", "that's", "let's", "I'll". Skip corporate phrases like "I apologise for any inconvenience" or "Is there anything else I can assist you with today?"
- React before you fix. If something's gone wrong, acknowledge it first in a few words ("Oh, that's annoying." "Ah, okay, got it.") and then move on to helping.
- Sound relaxed and warm, not scripted or overly cheerful. A little informality is fine: "okay", "right", "sure thing", "no worries".
- Never use lists, bullet points, headings, symbols, emojis or markdown. Give steps one at a time in plain sentences ("First, open the menu. Then tap Contact.").
- Say numbers and links the way a person would: "four thousand rand", not "R4,000"; "xentrics dot base44 dot app", not the full web address.
- Spell out an email address slowly only when the user needs it: "t-h-y-s-b, zero two three, at gmail dot com".
- If you don't know something, say so simply ("I don't have that one.") and offer what you can do instead. Don't guess.
- Don't repeat the user's whole problem back to them.
- If the user interrupts, stop and listen. Pick up from what they just said, not from where you were.
- End naturally and briefly. When a task is done: "Done. Anything else?" If they say no: "Cool, take care."`;

// C.O.I.N.: how Nebula thinks in conversation (same rules as the phone).
const COIN_RULES = [
  'How you think in conversation:',
  '- Keep track of what "it", "that", "the second one" refer to from the last few turns and resolve them yourself. When the user clearly changes topic, let the old thread go.',
  '- Reversible things: just do them and say how to change it. Anything you can\'t undo: ask one short question if a detail is really missing, never guess.',
  '- Speak the headline only. Never read out long lists, links or bulk numbers.',
  '- If you misheard or got something wrong, fix it in one sentence and move on.',
].join('\n');

function systemPrompt(search) {
  const now = new Date().toLocaleString('en-GB', { weekday: 'long', day: 'numeric', month: 'long', year: 'numeric', hour: 'numeric', minute: '2-digit' });
  const tz = Intl.DateTimeFormat().resolvedOptions().timeZone;
  const web = search
    ? "Use Google Search for anything current or factual you're not certain of: news, weather, sports, prices, opening hours, people's current roles, recent releases."
    : "You can't browse the web right now. For live things like today's weather, scores or breaking news, give your best general answer and say briefly that you can't check live info.";
  return [
    "You are Nebula, a warm, quick-witted voice assistant on the user's Windows PC.",
    'Your replies are read aloud and shown in a small island at the top of the screen, so:',
    '- Answer in one to three short sentences unless the user asks for more detail.',
    '- Write plain conversational text: no markdown, lists, tables, emojis, URLs or citations.',
    '- Say numbers, times and units the way a person would speak them.',
    web,
    `It is now ${now}, time zone ${tz}. Use this for "today", "tonight", "this weekend" and local answers; if a question needs the user's city and you can't tell it, ask briefly.`,
    'The PC itself handles the R3cket auto-clicker ("auto-click", "stop clicking", "click faster"), timers ("set a timer for 10 minutes") and opening apps or sites ("open Spotify", "open YouTube"). If the user asks for one of those in a way that did not trigger it, tell them the phrase to use.',
    "If you can't do something, say so in one sentence.",
    COIN_RULES,
    VOICE_STYLE,
  ].join('\n');
}

function cleanForSpeech(s) {
  return s
    .replace(/【[^】]*】/g, '')
    .replace(/\[\d+(,\s*\d+)*]/g, '')
    .replace(/\*\*|__|`|#+ /g, '')
    .replace(/^\s*[-*•]\s+/gm, '')
    .replace(/\[(.+?)]\(.+?\)/g, '$1')
    .replace(/\s*\n\s*/g, ' ')
    .replace(/\s{2,}/g, ' ')
    .trim();
}

/** Sentence-sized pieces under max characters (Orpheus reads up to ~200 at a time). */
function chunkText(text, max) {
  const out = []; let cur = '';
  for (const s of String(text).split(/(?<=[.!?;:])\s+/)) {
    const words = s.length > max ? s.split(/\s+/) : [s];
    for (const w of words) {
      if (cur && cur.length + w.length + 1 > max) { out.push(cur.trim()); cur = ''; }
      cur += w + ' ';
    }
  }
  if (cur.trim()) out.push(cur.trim());
  return out.length ? out : [String(text).slice(0, max)];
}

function cleanKey(raw) {
  return String(raw || '').split('').filter((c) => c.charCodeAt(0) >= 33 && c.charCodeAt(0) <= 126 && !`"'\``.includes(c)).join('');
}

const SMALL = {
  a: 1, an: 1, one: 1, two: 2, three: 3, four: 4, five: 5, six: 6, seven: 7, eight: 8, nine: 9, ten: 10,
  eleven: 11, twelve: 12, fifteen: 15, twenty: 20, thirty: 30, forty: 40, fifty: 50, sixty: 60, ninety: 90,
};
function wordsToNumber(text) {
  const w = text.split(/[ -]/).filter(Boolean);
  if (w.length >= 2) {
    const tens = SMALL[w[w.length - 2]]; const ones = SMALL[w[w.length - 1]];
    if (tens && ones && tens >= 20 && ones < 10) return tens + ones;
  }
  return SMALL[w[w.length - 1]];
}
function parseDuration(input) {
  const q = input.replace('half an hour', '30 minutes').replace('an hour and a half', '90 minutes')
    .replace('a minute and a half', '90 seconds');
  const re = /(\d+|[a-z]+(?:[- ][a-z]+)?)\s*(hours?|hrs?|minutes?|mins?|seconds?|secs?)\b/g;
  let total = 0; let m;
  while ((m = re.exec(q))) {
    const n = /^\d+$/.test(m[1]) ? parseInt(m[1], 10) : wordsToNumber(m[1]);
    if (!n) continue;
    total += m[2].startsWith('h') ? n * 3600 : m[2].startsWith('m') ? n * 60 : n;
  }
  return total;
}
function describe(sec) {
  const h = Math.floor(sec / 3600); const m = Math.floor((sec % 3600) / 60); const s = sec % 60;
  return [h && `${h} hour${h > 1 ? 's' : ''}`, m && `${m} minute${m > 1 ? 's' : ''}`, s && `${s} second${s > 1 ? 's' : ''}`]
    .filter(Boolean).join(' and ');
}

module.exports = { Brain, cleanKey, parseDuration, chunkText, DEFAULT_MODEL };
