const assert = require('assert');
const crypto = require('crypto');
function enc(k, n, pt, aad) {
  const c = crypto.createCipheriv('chacha20-poly1305', k, n, { authTagLength: 16 });
  c.setAAD(aad); return Buffer.concat([c.update(pt), c.final(), c.getAuthTag()]);
}
function dec(k, n, ct, aad) {
  const d = crypto.createDecipheriv('chacha20-poly1305', k, n, { authTagLength: 16 });
  d.setAAD(aad); d.setAuthTag(ct.slice(-16)); return Buffer.concat([d.update(ct.slice(0, -16)), d.final()]);
}
const k = crypto.randomBytes(32), n = crypto.randomBytes(12);
const pt = Buffer.from('hello'), aad = Buffer.from('hdr');
const ct = enc(k, n, pt, aad);
assert.strictEqual(dec(k, n, ct, aad).toString(), 'hello');
console.log('✓ ChaCha20-Poly1305 roundtrip');
const t = Buffer.from(ct); t[0] ^= 0xff;
assert.throws(() => dec(k, n, t, aad));
console.log('✓ tamper rejected');
assert.throws(() => dec(k, n, ct, Buffer.from('wrong')));
console.log('✓ AAD mismatch rejected');
console.log('All crypto tests passed');
