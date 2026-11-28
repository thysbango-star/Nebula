'use strict';
// Bring a bot to your meeting. Your bot listens on this PC — the meeting's sound (Zoom, Meet, Teams… whatever is
// playing) and your mic — turns it into a live transcript, answers questions about it while it runs, and when you
// end it, writes the notes (summary, decisions, action items with owners, open questions) in its chat.
// It does not join the meeting as a participant: nobody else sees or hears it.

const MAX_LINES = 4000;

class MeetingSession {
  /** o: { ws, brain, botId, title, emit } */
  constructor(o) {
    this.ws = o.ws; this.brain = o.brain; this.emit = o.emit || (() => {});
    this.botId = o.botId; this.title = String(o.title || '').trim().slice(0, 120) || 'Meeting';
    this.startedAt = Date.now(); this.lines = []; this.ended = false; this.paused = false;
    if (!this.bot()) throw new Error('No bot to bring.');
  }

  bot() { return this.ws.bot(this.botId); }
  stamp(at) { const s = Math.max(0, Math.round((at - this.startedAt) / 1000)); return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`; }

  state() { const b = this.bot(); return { botId: this.botId, name: b && b.name, title: this.title, startedAt: this.startedAt, paused: this.paused, lines: this.lines.slice(-60) }; }

  /** Something was said. who: 'you' (your mic) or 'others' (the meeting's sound). */
  heard(who, text) {
    text = String(text || '').replace(/\s+/g, ' ').trim();
    if (!text || this.ended || this.paused) return null;
    if (/^(thank you\.?|thanks for watching\.?|you\.?|\.+)$/i.test(text)) return null; // silence hallucinations
    const l = { who: who === 'you' ? 'you' : 'others', text: text.slice(0, 2000), at: Date.now() };
    this.lines.push(l); if (this.lines.length > MAX_LINES) this.lines.shift();
    this.emit({ type: 'line', line: { ...l, t: this.stamp(l.at) } });
    return l;
  }

  transcript() { return this.lines.map((l) => `[${this.stamp(l.at)}] ${l.who === 'you' ? 'You' : 'Others'}: ${l.text}`).join('\n'); }

  /** A quick question about the meeting so far, answered from the transcript only. */
  async ask(q) {
    q = String(q || '').trim(); if (!q) return '';
    const b = this.bot();
    const tx = this.transcript().slice(-24000);
    const sys = `You are ${b.name}${b.role ? `, ${b.role}` : ''}. You are quietly listening to a meeting on the user's PC (title: "${this.title}"). Lines marked "You" are the user; "Others" is everyone else in the meeting (you can't tell them apart). Answer the user's question in 1-4 short sentences using only the transcript. If it isn't in the transcript, say so. Never invent what someone said.`;
    const r = await this.brain.agentChat([{ role: 'system', content: sys }, { role: 'user', content: `Transcript so far:\n${tx || '(nothing yet)'}\n\nQuestion: ${q}` }], null, () => {}, { effort: 'low', maxTokens: 500, temperature: 0.2 });
    const a = String(r.content || '').trim();
    this.emit({ type: 'answer', q, a });
    return a;
  }

  /** Ends it and asks the bot (as a normal task in its chat) to write the notes from the transcript. */
  end() {
    if (this.ended) return null; this.ended = true;
    const b = this.bot(); const conv = this.ws.mainConv(this.botId, true);
    const secs = Math.round((Date.now() - this.startedAt) / 1000); const dur = `${Math.floor(secs / 60)} min`;
    if (!this.lines.length) { this.ws.event(conv.id, 'meeting', `Meeting “${this.title}” · ${dur} · nothing was heard`); this.ws.changed(); return { secs, lines: 0 }; }
    this.ws.event(conv.id, 'meeting', `Listened to “${this.title}” · ${dur} · ${this.lines.length} lines`);
    const ask = `Write the notes for the meeting I just had (“${this.title}”, ${dur}). Use only the transcript below — never invent what anyone said.\n\n` +
      'Give: a 2-3 sentence summary; decisions made; action items as a checklist with an owner and due date when they were said (otherwise "owner: ?"); open questions. Keep it tight. ' +
      'If I asked you to do something in the meeting, do it now (or say what you need).' +
      `\n\n[Attached file: ${this.title.replace(/[\]\n]/g, ' ')} — transcript.txt]\n\`\`\`\n${this.transcript().slice(0, 280000)}\n\`\`\``;
    this.ws.chat(this.botId, conv.id, ask);
    return { secs, lines: this.lines.length, bot: b && b.name };
  }
}

module.exports = { MeetingSession };
