const dgram = require('dgram');
const PORT = parseInt(process.env.PORT || '9999', 10);
const peers = new Map();
const server = dgram.createSocket('udp4');

function reply(sock, addr, port, obj) { sock.send(Buffer.from(JSON.stringify(obj)), port, addr); }
setInterval(() => {
  const now = Date.now();
  for (const [id, i] of peers.entries()) if (now - i.lastSeen > 5 * 60 * 1000) peers.delete(id);
}, 60000);

server.on('message', (msg, rinfo) => {
  let data; try { data = JSON.parse(msg.toString()); } catch { return; }
  console.log(`[rdv] ${data.type} from ${rinfo.address}:${rinfo.port}`);
  if (data.type === 'REGISTER') {
    peers.set(data.deviceId, { publicKey: data.publicKey, ip: rinfo.address,
      port: data.port || rinfo.port, lastSeen: Date.now() });
    reply(server, rinfo.address, rinfo.port, { type: 'REGISTERED',
      reflexive: { ip: rinfo.address, port: rinfo.port }, deviceId: data.deviceId });
  } else if (data.type === 'LOOKUP') {
    const t = peers.get(data.deviceId);
    reply(server, rinfo.address, rinfo.port, t
      ? { type: 'LOOKUP_OK', target: { deviceId: data.deviceId, publicKey: t.publicKey, ip: t.ip, port: t.port } }
      : { type: 'LOOKUP_FAIL', reason: 'unknown peer' });
  } else if (data.type === 'PUNCH') {
    const a = peers.get(data.from); const b = peers.get(data.to);
    if (a && b) {
      reply(server, a.ip, a.port, { type: 'PUNCH_TARGET', target: { ip: b.ip, port: b.port } });
      reply(server, b.ip, b.port, { type: 'PUNCH_TARGET', target: { ip: a.ip, port: a.port } });
    } else reply(server, rinfo.address, rinfo.port, { type: 'PUNCH_FAIL', reason: 'missing peer' });
  } else if (data.type === 'BIND') {
    reply(server, rinfo.address, rinfo.port, { type: 'BIND_OK',
      reflexive: { ip: rinfo.address, port: rinfo.port } });
  }
});
server.on('listening', () => { const a = server.address();
  console.log(`[rdv] UDP listening on ${a.address}:${a.port}`); });
server.bind(PORT);
