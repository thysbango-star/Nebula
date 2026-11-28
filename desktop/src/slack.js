'use strict';
// Slack for RovBots. You make one Slack app for Nebula (a pre-filled link does it) and paste its bot token. Every
// bot then posts under its own name (Slack shows "Research Bot · APP"), reads the channels the app is in, reacts,
// and can tag another bot by name ("@Copy Bot can you…") — which arrives in that bot's chat as a real request.
// The token is stored encrypted and never shown again. Nebula checks Slack every 20 s while a bot uses it.

const API = 'https://slack.com/api/';
const SCOPES = ['chat:write', 'chat:write.customize', 'channels:read', 'channels:history', 'groups:read', 'groups:history', 'reactions:read', 'reactions:write', 'users:read'];
const MANIFEST = {
  display_information: { name: 'Nebula Bots', description: 'Your RovBots from Nebula, in Slack.', background_color: '#5200F4' },
  features: { bot_user: { display_name: 'Nebula Bots', always_online: false } },
  oauth_config: { scopes: { bot: SCOPES } },
  settings: { org_deploy_enabled: false, socket_mode_enabled: false, token_rotation_enabled: false },
};
const manifestUrl = () => `https://api.slack.com/apps?new_app=1&manifest_json=${encodeURIComponent(JSON.stringify(MANIFEST))}`;
const MASK = '••••••••';
const LOOP_LIMIT = 6;          // bot→bot hand-offs per thread per hour
const POLL_MS = 20000;

/** An icon that matches the bot's colour (Slack needs a public image URL otherwise). */
function emojiFor(color) {
  const n = parseInt(String(color || '#5200F4').slice(1), 16) || 0; const r = n >> 16; const g = (n >> 8) & 255; const b = n & 255;
  const mx = Math.max(r, g, b); const mn = Math.min(r, g, b);
  if (mx < 60) return ':black_circle:'; if (mn > 200) return ':white_circle:';
  if (mx - mn < 30) return ':white_circle:';
  let h = 0; const d = mx - mn;
  if (mx === r) h = ((g - b) / d) % 6; else if (mx === g) h = (b - r) / d + 2; else h = (r - g) / d + 4; h = (h * 60 + 360) % 360;
  if (r > 120 && g > 60 && g < 150 && b < 90 && mx < 190) return ':large_brown_circle:';
  if (h < 15 || h >= 335) return ':red_circle:'; if (h < 40) return ':large_orange_circle:'; if (h < 70) return ':large_yellow_circle:';
  if (h < 170) return ':large_green_circle:'; if (h < 250) return ':large_blue_circle:'; return ':large_purple_circle:';
}

/** Which of these bots a message is aimed at: "@Copy Bot", "Copy Bot," at the start, or "cc Copy Bot". */
function mentioned(text, bots) {
  const t = String(text || '');
  return bots.filter((b) => {
    const n = b.name.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
    return new RegExp(`(^|[\\s(])@${n}\\b`, 'i').test(t) || new RegExp(`^\\s*${n}\\s*[,:]`, 'i').test(t) || new RegExp(`\\bcc:?\\s+@?${n}\\b`, 'i').test(t);
  });
}

class SlackHub {
  /**
   * o.get() → the stored settings object (in workspace.json), o.save(), o.encrypt/decrypt, o.fetch,
   * o.bots() → bots allowed to use Slack, o.deliver(bot, msg) → hand a message to a bot, o.changed()
   */
  constructor(o) {
    Object.assign(this, { fetch: (...a) => fetch(...a), encrypt: (s) => s, decrypt: (s) => s, changed() {}, deliver() {}, bots: () => [] }, o);
    this.users = new Map(); this.timer = null; this.busy = false; this.loops = new Map();
  }

  cfg() { return this.get() || {}; }
  connected() { const c = this.cfg(); return !!(c.token && c.status === 'connected'); }
  token() { const c = this.cfg(); return c.token ? this.decrypt(c.token) : ''; }

  /** What the UI may see (never the token). */
  info() { const c = this.cfg(); return { status: c.status || (c.token ? 'connecting' : 'off'), team: c.team || '', appName: c.appName || '', error: c.error || '', channels: c.channels || [], hasToken: !!c.token, token: c.token ? MASK : '', manifestUrl: manifestUrl(), lastCheck: c.lastCheck || 0 }; }

  async api(method, params = {}, token = this.token()) {
    if (!token) throw new Error('Slack isn\'t connected.');
    for (let tries = 0; tries < 3; tries++) {
      const body = new URLSearchParams(); for (const [k, v] of Object.entries(params)) if (v !== undefined && v !== null && v !== '') body.set(k, typeof v === 'object' ? JSON.stringify(v) : String(v));
      const r = await this.fetch(API + method, { method: 'POST', headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/x-www-form-urlencoded' }, body: body.toString() });
      if (r.status === 429) { const wait = Math.min(30, +(r.headers.get?.('retry-after') || 2)); await new Promise((ok) => setTimeout(ok, wait * 1000)); continue; }
      const j = await r.json().catch(() => ({ ok: false, error: `HTTP ${r.status}` }));
      if (!j.ok) { const e = new Error(SlackHub.explain(j.error)); e.code = j.error; throw e; }
      return j;
    }
    throw new Error('Slack is rate-limiting Nebula. Try again in a minute.');
  }

  static explain(code) {
    return ({ invalid_auth: 'That token isn\'t valid. Copy the "Bot User OAuth Token" (it starts with xoxb-).', not_authed: 'No token.', account_inactive: 'That Slack app was removed or its token revoked.', token_revoked: 'That token was revoked.',
      channel_not_found: 'Nebula Bots isn\'t in that channel. In Slack, open the channel and type /invite @Nebula Bots.', not_in_channel: 'Nebula Bots isn\'t in that channel. In Slack, type /invite @Nebula Bots there first.',
      missing_scope: 'The Slack app is missing a permission. Recreate it with the link in Nebula (it has every permission needed).', already_reacted: 'Already reacted.', invalid_name: 'Slack doesn\'t know that emoji.',
      ratelimited: 'Slack is rate-limiting Nebula.', msg_too_long: 'That message is too long for Slack.' })[code] || `Slack said: ${code}`;
  }

  /** Save and check a token; lists the channels the app is in. */
  async connect(token) {
    const c = this.cfg();
    const t = token && token !== MASK ? String(token).trim() : this.token();
    if (!/^xox[bp]-/.test(t)) throw new Error('Paste the "Bot User OAuth Token" from your Slack app (it starts with xoxb-).');
    Object.assign(c, { status: 'connecting', error: '' }); this.save(); this.changed();
    try {
      const a = await this.api('auth.test', {}, t);
      Object.assign(c, { token: this.encrypt(t), team: a.team, teamId: a.team_id, botUserId: a.user_id, botId: a.bot_id, appName: a.user, status: 'connected', error: '' });
      this.save();
      await this.refreshChannels();
      this.start();
      return this.info();
    } catch (e) { Object.assign(c, { status: 'error', error: e.message }); this.save(); this.changed(); throw e; }
  }

  disconnect() { this.stop(); const c = this.cfg(); for (const k of Object.keys(c)) delete c[k]; this.save(); this.changed(); }

  async refreshChannels() {
    const c = this.cfg(); const out = []; let cursor = '';
    for (let i = 0; i < 5; i++) {
      const r = await this.api('conversations.list', { types: 'public_channel,private_channel', exclude_archived: true, limit: 200, cursor });
      for (const ch of r.channels || []) if (ch.is_member) out.push({ id: ch.id, name: ch.name, private: !!ch.is_private });
      cursor = r.response_metadata && r.response_metadata.next_cursor; if (!cursor) break;
    }
    c.channels = out; this.save(); this.changed(); return out;
  }

  channelId(nameOrId) {
    const s = String(nameOrId || '').trim().replace(/^#/, ''); const chans = this.cfg().channels || [];
    const hit = chans.find((ch) => ch.id === s || ch.name.toLowerCase() === s.toLowerCase());
    if (hit) return hit.id;
    if (/^[CGD][A-Z0-9]{6,}$/.test(s)) return s;
    throw new Error(`Nebula Bots isn't in #${s}. ${chans.length ? `It's in: ${chans.map((ch) => `#${ch.name}`).join(', ')}.` : 'It isn\'t in any channel yet.'} In Slack, type /invite @Nebula Bots in the channel.`);
  }

  async userName(id) {
    if (!id) return 'someone'; if (this.users.has(id)) return this.users.get(id);
    try { const r = await this.api('users.info', { user: id }); const n = r.user.profile?.display_name || r.user.real_name || r.user.name; this.users.set(id, n); return n; } catch { return 'someone'; }
  }

  /** Readable messages (oldest first) with who wrote them. */
  async read(channel, limit = 20) {
    const id = this.channelId(channel);
    const r = await this.api('conversations.history', { channel: id, limit: Math.min(50, Math.max(1, +limit || 20)) });
    const out = [];
    for (const m of (r.messages || []).slice().reverse()) out.push({ ts: m.ts, thread_ts: m.thread_ts || null, from: await this.author(m), text: String(m.text || '').slice(0, 2000), reactions: (m.reactions || []).map((x) => `:${x.name}: ${x.count}`).join(' ') });
    return { channel: id, messages: out };
  }

  async author(m) { const c = this.cfg(); return m.bot_id && m.bot_id === c.botId ? (m.username || c.appName) : m.user ? await this.userName(m.user) : (m.username || 'an app'); }

  async post(bot, channel, text, threadTs) {
    const id = this.channelId(channel);
    const r = await this.api('chat.postMessage', { channel: id, text: String(text).slice(0, 3900), username: bot.name, icon_emoji: emojiFor(bot.color), thread_ts: threadTs || undefined, unfurl_links: false });
    return { channel: id, ts: r.ts, link: await this.permalink(id, r.ts) };
  }

  async permalink(channel, ts) { try { return (await this.api('chat.getPermalink', { channel, message_ts: ts })).permalink; } catch { return ''; } }

  async react(channel, ts, emoji) {
    const id = this.channelId(channel);
    try { await this.api('reactions.add', { channel: id, timestamp: ts, name: String(emoji || 'thumbsup').replace(/:/g, '') }); } catch (e) { if (e.code !== 'already_reacted') throw e; }
    return { channel: id, ts };
  }

  // ------------------------------------------------ listening: bots get messages that name them
  start() { if (this.timer) return; this.timer = setInterval(() => this.poll().catch(() => {}), POLL_MS); if (this.timer.unref) this.timer.unref(); setTimeout(() => this.poll().catch(() => {}), 1500).unref?.(); }
  stop() { clearInterval(this.timer); this.timer = null; }

  async poll() {
    if (this.busy || !this.connected()) return 0; const bots = this.bots(); if (!bots.length) return 0;
    this.busy = true; let delivered = 0;
    try {
      const c = this.cfg(); c.seen = c.seen || {};
      for (const ch of c.channels || []) {
        const since = c.seen[ch.id];
        const r = await this.api('conversations.history', { channel: ch.id, limit: 30, oldest: since || undefined });
        const msgs = (r.messages || []).filter((m) => !since || +m.ts > +since).sort((a, b) => +a.ts - +b.ts);
        if (!since) { c.seen[ch.id] = msgs.length ? msgs[msgs.length - 1].ts : String(Date.now() / 1000); continue; } // first look: start from now
        for (const m of msgs) {
          c.seen[ch.id] = m.ts;
          if (m.subtype && m.subtype !== 'bot_message' && m.subtype !== 'thread_broadcast') continue;
          const from = await this.author(m); const fromBot = m.bot_id && m.bot_id === c.botId;
          for (const bot of mentioned(m.text, bots)) {
            if (fromBot && from === bot.name) continue; // never itself
            const thread = m.thread_ts || m.ts; const key = `${ch.id}:${thread}`;
            if (fromBot) { const l = (this.loops.get(key) || []).filter((t) => Date.now() - t < 3600e3); if (l.length >= LOOP_LIMIT) continue; l.push(Date.now()); this.loops.set(key, l); }
            this.deliver(bot, { channel: ch.id, channelName: ch.name, ts: m.ts, thread, from, fromBot: !!fromBot, text: String(m.text || '').slice(0, 4000) });
            delivered++;
          }
        }
      }
      c.lastCheck = Date.now(); this.save();
    } catch (e) {
      const c = this.cfg(); if (['invalid_auth', 'account_inactive', 'token_revoked'].includes(e.code)) { c.status = 'error'; c.error = e.message; this.stop(); this.save(); this.changed(); }
    } finally { this.busy = false; }
    return delivered;
  }
}

module.exports = { SlackHub, emojiFor, mentioned, manifestUrl, MANIFEST, SCOPES, MASK };
