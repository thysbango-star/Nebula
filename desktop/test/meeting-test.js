'use strict';
// Meetings: a bot listens on this PC, answers questions from the transcript only, and writes the notes after.
const assert = require('assert');
const fs = require('fs'); const os = require('os'); const path = require('path'); const Module = require('module');
const realLoad = Module._load;
Module._load = function (req, ...rest) { if (req === 'electron') return { shell: { openExternal: async () => {} }, clipboard: { writeText() {}, readText: () => '' } }; return realLoad.call(this, req, ...rest); };
const { Store } = require('../src/store');
const { Agent, TOOLS, step, toolMsg } = require('../src/agent');
const { Workspace } = require('../src/workspace');
const { MeetingSession } = require('../src/meeting');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const until = async (fn, ms = 4000, what = 'condition') => { const t0 = Date.now(); while (!fn()) { if (Date.now() - t0 > ms) throw new Error(`timed out waiting for ${what}`); await sleep(10); } };

(async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'nbmeet-'));
  const store = new Store(dir); const asked = [];
  const brain = { handleLocal: () => null, async test() { return 'ok'; }, async search() { return { text: '', sources: [] }; },
    async agentChat(m, tools, _w, opts) { await sleep(3); if (!tools) { asked.push({ m, opts }); return { content: 'Priya owns the pricing page, due Friday.', tool_calls: [] }; } return { content: '**Summary** — launch moves to 12 Dec.\n\n- [ ] Pricing page — owner: Priya, due Fri', tool_calls: [] }; } };
  const ws = new Workspace({ dir, store, brain, config: { get: () => '', set() {} }, AgentClass: Agent, engine: { step, toolMsg, TOOLS }, slackAutoStart: false,
    agentDeps: { printPdf: async () => Buffer.from(''), launch: async () => ({ ok: true }), foreground: null, timer() {}, clicker: async () => 'ok', onActivity() {}, screenshot: null, sound() {}, hasKey: () => true }, notify() {} });
  const pm = ws.installTemplate('pm');
  const ev = []; const m = new MeetingSession({ ws, brain, botId: pm.id, title: 'Launch standup', emit: (e) => ev.push(e) });
  assert.throws(() => new MeetingSession({ ws, brain, botId: 'nope' }), /No bot/);

  // what was said, by whom
  m.heard('others', 'We are moving the launch to the twelfth of December.');
  m.heard('you', 'Priya, can you own the pricing page by Friday?');
  m.heard('others', 'Thank you.'); // a silence hallucination
  m.heard('others', '   ');
  assert.strictEqual(m.lines.length, 2); assert.strictEqual(ev.filter((e) => e.type === 'line').length, 2);
  assert.match(m.transcript(), /\[0:00\] Others: We are moving the launch[\s\S]*You: Priya, can you own/);
  m.paused = true; m.heard('you', 'off the record'); m.paused = false; assert.strictEqual(m.lines.length, 2, 'nothing is kept while paused');

  // a question answered from the transcript only, fast
  const a = await m.ask('Who owns the pricing page?');
  assert.match(a, /Priya/); assert.match(asked[0].m[0].content, /using only the transcript/); assert.match(asked[0].m[1].content, /Priya, can you own the pricing page/);
  assert.strictEqual(asked[0].opts.effort, 'low');

  // the end: the bot writes the notes in its chat, from the transcript (attached)
  const r = m.end(); assert.strictEqual(r.lines, 2); assert.strictEqual(m.end(), null, 'ends once');
  const conv = ws.mainConv(pm.id);
  assert.ok(conv.messages.some((x) => x.role === 'event' && x.kind === 'meeting' && /Listened to “Launch standup”/.test(x.text)));
  const req = conv.messages.find((x) => x.role === 'user' && /Write the notes for the meeting/.test(x.text));
  assert.ok(req && /\[Attached file: Launch standup — transcript.txt\]/.test(req.text) && /never invent/.test(req.text));
  await until(() => conv.messages.some((x) => x.role === 'assistant' && /Pricing page — owner: Priya/.test(x.text)), 4000, 'notes');
  assert.ok(conv.messages.some((x) => x.role === 'assistant' && /\*\*Summary\*\*/.test(x.text)), 'notes keep their formatting');

  // an empty meeting leaves a note and no request
  const m2 = new MeetingSession({ ws, brain, botId: pm.id, title: 'Quiet one' }); const before = conv.messages.filter((x) => x.role === 'user').length;
  assert.strictEqual(m2.end().lines, 0); assert.strictEqual(ws.mainConv(pm.id).messages.filter((x) => x.role === 'user').length, before);
  ws.close(); console.log('meeting-test: all good'); process.exit(0);
})().catch((e) => { console.error(e); process.exit(1); });
