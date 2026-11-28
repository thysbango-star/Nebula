'use strict';
// Slack for RovBots against a fake Slack API: connecting, posting under the bot's own name (with approval),
// reading, reacting, mentions from people and from other bots arriving in a bot's chat, and loop limits.
const assert = require('assert');
const fs = require('fs'); const os = require('os'); const path = require('path'); const Module = require('module');
const realLoad = Module._load;
Module._load = function (req, ...rest) { if (req === 'electron') return { shell: { openExternal: async () => {} }, clipboard: { writeText() {}, readText: () => '' } }; return realLoad.call(this, req, ...rest); };
const { Store } = require('../src/store');
const { Agent, TOOLS, step, toolMsg } = require('../src/agent');
const { Workspace, sensitiveScan } = require('../src/workspace');
const { emojiFor, mentioned, manifestUrl, SCOPES } = require('../src/slack');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const until = async (fn, ms = 4000, what = 'condition') => { const t0 = Date.now(); while (!fn()) { if (Date.now() - t0 > ms) throw new Error(`timed out waiting for ${what}`); await sleep(10); } };

// ---------------------------------------------------------------- pure parts
assert.strictEqual(emojiFor('#E8483F'), ':red_circle:'); assert.strictEqual(emojiFor('#3B93F0'), ':large_blue_circle:'); assert.strictEqual(emojiFor('#5200F4'), ':large_purple_circle:'); assert.strictEqual(emojiFor('#0A0A0C'), ':black_circle:');
const B = [{ name: 'Copy Bot' }, { name: 'Research Bot' }];
assert.deepStrictEqual(mentioned('@Copy Bot can you draft this?', B).map((b) => b.name), ['Copy Bot']);
assert.deepStrictEqual(mentioned('Research Bot, what did testers say? cc @Copy Bot', B).map((b) => b.name).sort(), ['Copy Bot', 'Research Bot']);
assert.deepStrictEqual(mentioned('the copy bottle is empty', B), []);
assert.deepStrictEqual(sensitiveScan('Year one: $8M in revenue. Send to cfo@pendel.com'), ['money amounts ($8M)', 'financial details', 'email address (cfo@pendel.com)']);
assert.deepStrictEqual(sensitiveScan('The new headphones campaign is live!'), []);
assert.match(decodeURIComponent(manifestUrl()), /"chat:write.customize"/); assert.ok(SCOPES.includes('reactions:write'));

// ---------------------------------------------------------------- a fake Slack
function fakeSlack() {
  const S = { posts: [], reactions: [], channels: { C1: { id: 'C1', name: 'launch', is_member: true, msgs: [] }, C2: { id: 'C2', name: 'random', is_member: false, msgs: [] } }, ts: Math.floor(Date.now() / 1000) };
  const ok = (o) => ({ status: 200, headers: { get: () => null }, json: async () => ({ ok: true, ...o }) });
  const err = (e) => ({ status: 200, headers: { get: () => null }, json: async () => ({ ok: false, error: e }) });
  S.say = (ch, m) => { S.ts = Math.max(S.ts + 1, Math.ceil(Date.now() / 1000)); const msg = { ts: `${S.ts}.000100`, ...m }; S.channels[ch].msgs.unshift(msg); return msg; };
  S.fetch = async (url, init) => {
    const method = url.split('/api/')[1]; const p = Object.fromEntries(new URLSearchParams(init.body)); const tok = init.headers.Authorization.split(' ')[1];
    if (tok !== 'xoxb-good') return err('invalid_auth');
    if (method === 'auth.test') return ok({ team: 'Rovian', team_id: 'T1', user_id: 'U_BOT', bot_id: 'B_NEB', user: 'nebula_bots' });
    if (method === 'conversations.list') return ok({ channels: Object.values(S.channels).map(({ msgs, ...c }) => c) });
    if (method === 'conversations.history') { const c = S.channels[p.channel]; if (!c || !c.is_member) return err('not_in_channel'); return ok({ messages: c.msgs.filter((m) => !p.oldest || +m.ts > +p.oldest).slice(0, +p.limit || 100) }); }
    if (method === 'chat.postMessage') { const c = S.channels[p.channel]; if (!c || !c.is_member) return err('not_in_channel'); const m = S.say(p.channel, { text: p.text, bot_id: 'B_NEB', username: p.username, icon_emoji: p.icon_emoji, thread_ts: p.thread_ts, subtype: 'bot_message' }); S.posts.push({ ...p, ts: m.ts }); return ok({ ts: m.ts, channel: p.channel }); }
    if (method === 'chat.getPermalink') return ok({ permalink: `https://rovian.slack.com/archives/${p.channel}/p${p.message_ts.replace('.', '')}` });
    if (method === 'reactions.add') { S.reactions.push(p); return ok({}); }
    if (method === 'users.info') return ok({ user: { name: 'thys', real_name: 'Thys', profile: { display_name: 'Thys' } } });
    return err('unknown_method');
  };
  return S;
}

(async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'nbslack-'));
  const store = new Store(dir); const slack = fakeSlack();
  const script = {};
  const call = (name, args) => ({ content: '', tool_calls: [{ id: `c${Math.random().toString(36).slice(2, 8)}`, type: 'function', function: { name, arguments: JSON.stringify(args) } }] });
  const brain = { handleLocal: () => null, async test() { return 'ok'; }, async search() { return { text: '', sources: [] }; },
    async agentChat(m) { await sleep(3); const who = (/^You are ([^,—\n]+)/.exec(m[0].content) || [])[1]?.trim(); const q = script[who] || []; const n = q.shift(); return n ? (typeof n === 'function' ? n(m) : n) : { content: 'Done.', tool_calls: [] }; } };
  const ws = new Workspace({ dir, store, brain, config: { get: () => '', set() {} }, AgentClass: Agent, engine: { step, toolMsg, TOOLS }, fetchImpl: slack.fetch, slackAutoStart: false,
    encrypt: (s) => `enc:${s}`, decrypt: (s) => s.replace(/^enc:/, ''),
    agentDeps: { printPdf: async () => Buffer.from(''), launch: async () => ({ ok: true }), foreground: null, timer() {}, clicker: async () => 'ok', onActivity() {}, screenshot: null, sound() {}, hasKey: () => true }, notify() {} });
  ws.setProfile({ name: 'Thys', onboarded: true });

  // 1. Connecting: a wrong token is explained; the right one lists only channels the app is in, and is stored encrypted.
  await assert.rejects(() => ws.slackAct('connect', { token: 'nope' }), /xoxb-/);
  await assert.rejects(() => ws.slackAct('connect', { token: 'xoxb-bad' }), /isn't valid/);
  const info = await ws.slackAct('connect', { token: 'xoxb-good' });
  ws.slack.stop();
  assert.strictEqual(info.team, 'Rovian'); assert.deepStrictEqual(info.channels.map((c) => c.name), ['launch']);
  assert.strictEqual(ws.data.slack.token, 'enc:xoxb-good', 'the token is encrypted at rest');
  assert.ok(!JSON.stringify(ws.snapshot().slack).includes('xoxb-good'), 'the UI never gets the token');

  const research = ws.saveBot({ name: 'Research Bot', role: 'Researcher', caps: ['slack', 'web'], autonomy: 'supervised', color: '#3B93F0' });
  const copy = ws.saveBot({ name: 'Copy Bot', role: 'Copywriter', caps: ['slack', 'files'], autonomy: 'independent', color: '#2FBFA0' });
  const plain = ws.saveBot({ name: 'Plain Bot', caps: ['web'] });
  assert.match(ws.prompt(research, ws.mainConv(research.id, true)), /## Slack \(Rovian\)[\s\S]*#launch[\s\S]*@Copy Bot/);
  assert.doesNotMatch(ws.prompt(plain, ws.mainConv(plain.id, true)), /## Slack/, 'only bots with Slack switched on see it');

  // 2. Posting needs approval for a supervised bot, and goes out under the bot's own name and colour.
  script['Research Bot'] = [call('slack_post', { channel: 'launch', text: '@marketing Can we work this feedback into the ad concepts? cc @Copy Bot' }), { content: 'Posted it.', tool_calls: [] }];
  const rc = ws.mainConv(research.id, true); ws.chat(research.id, rc.id, 'Share the tester feedback in #launch and loop in Copy Bot');
  await until(() => ws.tasks().some((t) => t.botId === research.id && t.status === 'REQUIRES_INPUT'), 4000, 'approval');
  const t = ws.tasks().find((x) => x.botId === research.id && x.status === 'REQUIRES_INPUT');
  assert.strictEqual(t.input.card.app, 'Slack'); assert.match(t.input.card.destination, /#launch/); assert.match(t.input.card.content, /cc @Copy Bot/); assert.match(t.input.card.shares, /everyone in the channel/); assert.deepStrictEqual(t.input.card.warn, [], 'nothing sensitive in that post');
  assert.strictEqual(slack.posts.length, 0, 'nothing is posted before you allow it');
  ws.answer(t.id, ['Approve']);
  await until(() => slack.posts.length === 1, 4000, 'post');
  assert.strictEqual(slack.posts[0].username, 'Research Bot'); assert.strictEqual(slack.posts[0].icon_emoji, ':large_blue_circle:');
  await until(() => ws.store.task(t.id).status === 'COMPLETED', 4000, 'task done');
  assert.ok(ws.store.task(t.id).steps.some((s) => /Posted in Slack #launch/.test(s.label) && s.verified));

  // 3. Listening: the first check starts from "now"; then a bot's @mention of another bot reaches that bot's chat.
  slack.channels.C1.msgs = slack.channels.C1.msgs.slice(1); // forget the post above, so the first look is clean
  await ws.slack.poll();
  const before = ws.mainConv(copy.id, true).messages.length;
  slack.say('C1', { text: '@Copy Bot can you turn the feedback into three ad lines?', user: 'U_THYS' });
  script['Copy Bot'] = [call('slack_react', { channel: 'launch', ts: 'X', emoji: 'thumbsup' }), call('slack_post', { channel: 'launch', text: "I'm on it.", thread_ts: 'T' }), { content: 'Replied.', tool_calls: [] }];
  assert.strictEqual(await ws.slack.poll(), 1);
  const cc = ws.mainConv(copy.id);
  assert.ok(cc.messages.some((m) => m.role === 'event' && /Thys mentioned Copy Bot in #launch/.test(m.text)));
  assert.ok(cc.messages.some((m) => m.role === 'user' && /\[Slack · #launch · Thys\]/.test(m.text) && /thread_ts/.test(m.text)));
  await until(() => slack.posts.some((p) => p.username === 'Copy Bot'), 4000, 'copy bot reply');
  assert.ok(slack.reactions.length === 1, 'an independent bot reacts without asking');
  assert.ok(cc.messages.length > before);

  // 4. Bots never get their own messages, and bot↔bot ping-pong in one thread stops at the limit.
  const n0 = ws.mainConv(research.id).messages.filter((m) => m.role === 'user').length;
  slack.say('C1', { text: '@Research Bot reminder to self', bot_id: 'B_NEB', username: 'Research Bot', subtype: 'bot_message' });
  await ws.slack.poll();
  assert.strictEqual(ws.mainConv(research.id).messages.filter((m) => m.role === 'user').length, n0, 'a bot doesn\'t answer itself');
  let delivered = 0;
  for (let i = 0; i < 9; i++) { slack.say('C1', { text: `@Copy Bot ping ${i}`, bot_id: 'B_NEB', username: 'Research Bot', subtype: 'bot_message', thread_ts: '5000.1' }); delivered += await ws.slack.poll(); }
  assert.strictEqual(delivered, 6, 'at most 6 bot-to-bot hand-offs per thread per hour');

  // 5. A channel the app isn't in gets a clear fix.
  await assert.rejects(() => ws.slack.read('random'), /\/invite @Nebula Bots/);
  // 6. Disconnecting forgets the token.
  await ws.slackAct('disconnect'); assert.ok(!ws.data.slack.token); assert.strictEqual(ws.snapshot().slack.status, 'off');
  ws.close();
  console.log('slack-test: all good');
  process.exit(0);
})().catch((e) => { console.error(e); process.exit(1); });
