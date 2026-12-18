const assert = require('assert');
class SimLayer {
  constructor() { this.sendSeq = 0; this.recvExpected = 0; this.recvSeen = new Map();
    this.pending = new Map(); this.highestAck = -1; this.ackBitmap = 0n; }
  send(p) { const s = this.sendSeq++; this.pending.set(s, { p }); return s; }
  receive(seq, payload) {
    if (seq < this.recvExpected || this.recvSeen.has(seq)) return [];
    const out = [];
    if (seq === this.recvExpected) {
      out.push(payload); this.recvExpected++;
      while (this.recvSeen.has(this.recvExpected)) {
        out.push(this.recvSeen.get(this.recvExpected));
        this.recvSeen.delete(this.recvExpected); this.recvExpected++;
      }
    } else if (seq < this.recvExpected + 128) this.recvSeen.set(seq, payload);
    return out;
  }
  applyAck(ack, bm) {
    if (ack > this.highestAck) { this.highestAck = ack; this.ackBitmap = bm; }
    else if (ack === this.highestAck) this.ackBitmap |= bm;
    for (const s of [...this.pending.keys()]) {
      if (s <= this.highestAck) this.pending.delete(s);
      else if (s <= this.highestAck + 64) {
        const bit = s - this.highestAck - 1;
        if ((this.ackBitmap >> BigInt(bit)) & 1n) this.pending.delete(s);
      }
    }
  }
}
const b = new SimLayer();
b.receive(0, 'hello');
assert.strictEqual(b.receive(0, 'hello').length, 0);
console.log('✓ duplicate rejected');
const b2 = new SimLayer();
b2.receive(1, 'second');
const out = b2.receive(0, 'first');
assert.strictEqual(out.length, 2);
console.log('✓ reorder buffer works');
const a = new SimLayer();
a.send('a'); a.send('b'); a.send('c');
a.applyAck(0, 0b10n);
assert.strictEqual(a.pending.size, 1);
console.log('✓ SACK clears acked');
console.log('All reliability tests passed');
