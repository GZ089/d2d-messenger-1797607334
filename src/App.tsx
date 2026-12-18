import React, { useEffect, useState } from 'react';
import {
  SafeAreaView, View, Text, StyleSheet, TouchableOpacity, useColorScheme,
  ScrollView, TextInput, ActivityIndicator, Alert,
} from 'react-native';
import { D2D } from './services/D2DBridge';
import { light, dark } from './theme/theme';
import type { Profile, Contact, ChatMessage, DiagnosticsInfo } from './types';

type Screen =
  | { name: 'welcome' } | { name: 'register' } | { name: 'home' }
  | { name: 'contacts' } | { name: 'chat'; peerId: string; peerName: string }
  | { name: 'diagnostics' } | { name: 'addDevice' };

export default function App() {
  const theme = useColorScheme() === 'dark' ? dark : light;
  const [screen, setScreen] = useState<Screen>({ name: 'welcome' });
  const [profile, setProfile] = useState<Profile | null>(null);
  const [contacts, setContacts] = useState<Contact[]>([]);
  const [messages, setMessages] = useState<Record<string, ChatMessage[]>>({});
  const [transportOn, setTransportOn] = useState(false);

  useEffect(() => {
    D2D.getProfile().then((p) => { if (p) { setProfile(p); setScreen({ name: 'home' }); } }).catch(() => {});
  }, []);

  useEffect(() => {
    const s1 = D2D.onMessage((m) => {
      const msg: ChatMessage = { messageId: m.messageId, peerId: m.peerId, text: m.text,
        timestamp: m.ts, outgoing: false, status: 'received' };
      setMessages((p) => ({ ...p, [m.peerId]: [...(p[m.peerId] || []), msg] }));
    });
    const s2 = D2D.onPeerStatus((s) =>
      setContacts((p) => p.map((c) => c.deviceId === s.deviceId ? { ...c, online: s.online } : c)));
    return () => { s1.remove(); s2.remove(); };
  }, []);

  const startTransport = async () => {
    try { const r = await D2D.startTransport(); setTransportOn(r.running); }
    catch (e: any) { Alert.alert('Transport', e.message); }
  };

  return (
    <SafeAreaView style={[styles.root, { backgroundColor: theme.bg }]}>
      {screen.name === 'welcome' && (
        <View style={styles.center}>
          <Text style={{ fontSize: 40, fontWeight: '800', color: theme.text }}>D2D</Text>
          <Text style={{ color: theme.muted, marginTop: 8, textAlign: 'center' }}>
            Direct device-to-device{'\n'}UDP · End-to-end encrypted
          </Text>
          <TouchableOpacity style={[styles.btn, { backgroundColor: theme.accent, marginTop: 48 }]}
            onPress={() => setScreen({ name: 'register' })}>
            <Text style={styles.btnText}>Get Started</Text>
          </TouchableOpacity>
        </View>
      )}
      {screen.name === 'register' && <Register theme={theme} onDone={(p) => { setProfile(p); setScreen({ name: 'home' }); }} />}
      {screen.name === 'home' && profile && (
        <Home profile={profile} theme={theme} transportOn={transportOn} contacts={contacts}
          onStartTransport={startTransport}
          onContacts={() => setScreen({ name: 'contacts' })}
          onDiagnostics={() => setScreen({ name: 'diagnostics' })}
          onAdd={() => setScreen({ name: 'addDevice' })}
          onOpenChat={(peerId, peerName) => setScreen({ name: 'chat', peerId, peerName })} />
      )}
      {screen.name === 'contacts' && (
        <ContactsScreen theme={theme} contacts={contacts}
          onOpenChat={(peerId, peerName) => setScreen({ name: 'chat', peerId, peerName })}
          onBack={() => setScreen({ name: 'home' })} />
      )}
      {screen.name === 'addDevice' && (
        <AddDevice theme={theme}
          onCancel={() => setScreen({ name: 'home' })}
          onAdd={(c) => { setContacts((p) => [...p, c]); setScreen({ name: 'home' }); }} />
      )}
      {screen.name === 'chat' && (
        <ChatScreen theme={theme} peerId={screen.peerId} peerName={screen.peerName}
          messages={messages[screen.peerId] || []}
          onSend={async (text) => {
            const messageId = `${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;
            const msg: ChatMessage = { messageId, peerId: screen.peerId, text,
              timestamp: Date.now(), outgoing: true, status: 'pending' };
            setMessages((p) => ({ ...p, [screen.peerId]: [...(p[screen.peerId] || []), msg] }));
            try {
              await D2D.sendMessage(screen.peerId, messageId, text);
              setMessages((p) => ({ ...p, [screen.peerId]: (p[screen.peerId] || []).map((x) =>
                x.messageId === messageId ? { ...x, status: 'sent' } : x) }));
            } catch {
              setMessages((p) => ({ ...p, [screen.peerId]: (p[screen.peerId] || []).map((x) =>
                x.messageId === messageId ? { ...x, status: 'failed' } : x) }));
            }
          }}
          onBack={() => setScreen({ name: 'home' })} />
      )}
      {screen.name === 'diagnostics' && (
        <DiagnosticsScreen theme={theme} onBack={() => setScreen({ name: 'home' })} />
      )}
    </SafeAreaView>
  );
}

function Register({ onDone, theme }: any) {
  const [name, setName] = useState(''); const [id, setId] = useState(''); const [busy, setBusy] = useState(false);
  useEffect(() => { D2D.generateDeviceId().then(setId); }, []);
  const reg = async () => {
    if (!name.trim()) { Alert.alert('Error', 'Enter your name'); return; }
    setBusy(true);
    try { onDone(await D2D.initProfile(name.trim(), id)); }
    catch (e: any) { Alert.alert('Register failed', e.message); }
    finally { setBusy(false); }
  };
  return (
    <ScrollView contentContainerStyle={{ padding: 24 }}>
      <Text style={[styles.h1, { color: theme.text }]}>Create identity</Text>
      <Text style={[styles.label, { color: theme.muted }]}>Display Name</Text>
      <TextInput style={[styles.input, { color: theme.text, borderColor: theme.border }]}
        value={name} onChangeText={setName} placeholder="Your name" placeholderTextColor={theme.muted} />
      <Text style={[styles.label, { color: theme.muted }]}>Device ID (auto-generated)</Text>
      <View style={styles.row}>
        <TextInput style={[styles.input, { color: theme.text, borderColor: theme.border, flex: 1 }]}
          value={id} editable={false} />
        <TouchableOpacity style={[styles.btnSmall, { backgroundColor: theme.accent, marginLeft: 8 }]}
          onPress={() => D2D.generateDeviceId().then(setId)}>
          <Text style={styles.btnText}>↻</Text>
        </TouchableOpacity>
      </View>
      <TouchableOpacity style={[styles.btn, { backgroundColor: theme.accent, marginTop: 32 }]}
        onPress={reg} disabled={busy}>
        {busy ? <ActivityIndicator color="#fff" /> : <Text style={styles.btnText}>Register</Text>}
      </TouchableOpacity>
    </ScrollView>
  );
}

function Home({ profile, theme, transportOn, onStartTransport, onContacts, onDiagnostics, onAdd, contacts, onOpenChat }: any) {
  return (
    <ScrollView contentContainerStyle={{ padding: 20 }}>
      <View style={[styles.card, { backgroundColor: theme.surface }]}>
        <Text style={{ color: theme.muted, fontSize: 12 }}>DEVICE ID</Text>
        <Text style={{ color: theme.text, fontSize: 32, fontWeight: '800' }}>{profile.deviceId}</Text>
        <Text style={{ color: theme.text, fontSize: 16, marginTop: 8 }}>{profile.name}</Text>
        <Text style={{ color: theme.muted, fontSize: 11, fontFamily: 'monospace' }}>{profile.fingerprint}</Text>
        <View style={[styles.row, { marginTop: 12 }]}>
          <View style={[styles.dot, { backgroundColor: transportOn ? theme.success : theme.danger }]} />
          <Text style={{ color: theme.muted, marginLeft: 6 }}>
            {transportOn ? 'UDP running' : 'UDP stopped'}
          </Text>
        </View>
      </View>
      <View style={[styles.row, { marginTop: 16 }]}>
        <TouchableOpacity style={[styles.btn, { backgroundColor: theme.accent, flex: 1 }]} onPress={onStartTransport}>
          <Text style={styles.btnText}>{transportOn ? 'Restart' : 'Start'} UDP</Text>
        </TouchableOpacity>
        <TouchableOpacity style={[styles.btn, { backgroundColor: theme.surface, flex: 1, marginLeft: 8 }]} onPress={onContacts}>
          <Text style={[styles.btnText, { color: theme.text }]}>Contacts</Text>
        </TouchableOpacity>
      </View>
      <View style={[styles.row, { marginTop: 8 }]}>
        <TouchableOpacity style={[styles.btn, { backgroundColor: theme.surface, flex: 1 }]} onPress={onAdd}>
          <Text style={[styles.btnText, { color: theme.text }]}>+ Add Device</Text>
        </TouchableOpacity>
        <TouchableOpacity style={[styles.btn, { backgroundColor: theme.surface, flex: 1, marginLeft: 8 }]} onPress={onDiagnostics}>
          <Text style={[styles.btnText, { color: theme.text }]}>Diagnostics</Text>
        </TouchableOpacity>
      </View>
      {contacts.length > 0 && <>
        <Text style={[styles.h2, { color: theme.text }]}>Contacts</Text>
        {contacts.map((c: Contact) => (
          <TouchableOpacity key={c.deviceId} style={[styles.contactRow, { backgroundColor: theme.surface }]}
            onPress={() => onOpenChat(c.deviceId, c.name)}>
            <View style={[styles.dot, { backgroundColor: c.online ? theme.success : theme.muted }]} />
            <View style={{ flex: 1, marginLeft: 12 }}>
              <Text style={{ color: theme.text, fontWeight: '600' }}>{c.name}</Text>
              <Text style={{ color: theme.muted, fontSize: 12 }}>{c.deviceId}</Text>
            </View>
          </TouchableOpacity>
        ))}
      </>}
    </ScrollView>
  );
}

function ContactsScreen({ theme, contacts, onOpenChat, onBack }: any) {
  return (
    <ScrollView contentContainerStyle={{ padding: 20 }}>
      <TouchableOpacity onPress={onBack}><Text style={{ color: theme.accent }}>← Back</Text></TouchableOpacity>
      <Text style={[styles.h1, { color: theme.text }]}>Contacts</Text>
      {contacts.length === 0 && <Text style={{ color: theme.muted, marginTop: 24 }}>No contacts yet.</Text>}
      {contacts.map((c: Contact) => (
        <TouchableOpacity key={c.deviceId} style={[styles.contactRow, { backgroundColor: theme.surface }]}
          onPress={() => onOpenChat(c.deviceId, c.name)}>
          <View style={[styles.dot, { backgroundColor: c.online ? theme.success : theme.muted }]} />
          <View style={{ flex: 1, marginLeft: 12 }}>
            <Text style={{ color: theme.text, fontWeight: '600' }}>{c.name}</Text>
            <Text style={{ color: theme.muted, fontSize: 12 }}>{c.deviceId}</Text>
          </View>
        </TouchableOpacity>
      ))}
    </ScrollView>
  );
}

function AddDevice({ theme, onCancel, onAdd }: any) {
  const [id, setId] = useState(''); const [name, setName] = useState('');
  const [pub, setPub] = useState(''); const [host, setHost] = useState(''); const [port, setPort] = useState('7777');
  const add = async () => {
    if (!id.trim() || !pub.trim()) { Alert.alert('Error', 'ID and public key required'); return; }
    try {
      await D2D.initiateHandshake(id.trim(), pub.trim(), host.trim(), parseInt(port, 10));
      onAdd({ deviceId: id.trim(), name: name.trim() || id.trim(), fingerprint: '', publicKeyHex: pub.trim(), online: false });
    } catch (e: any) { Alert.alert('Handshake failed', e.message); }
  };
  return (
    <ScrollView contentContainerStyle={{ padding: 20 }}>
      <TouchableOpacity onPress={onCancel}><Text style={{ color: theme.accent }}>← Back</Text></TouchableOpacity>
      <Text style={[styles.h1, { color: theme.text }]}>Add Device</Text>
      <Text style={[styles.label, { color: theme.muted }]}>Device ID</Text>
      <TextInput style={[styles.input, { color: theme.text, borderColor: theme.border }]}
        value={id} onChangeText={setId} keyboardType="number-pad" maxLength={6} placeholder="482193" placeholderTextColor={theme.muted} />
      <Text style={[styles.label, { color: theme.muted }]}>Contact name</Text>
      <TextInput style={[styles.input, { color: theme.text, borderColor: theme.border }]}
        value={name} onChangeText={setName} placeholder="Ali" placeholderTextColor={theme.muted} />
      <Text style={[styles.label, { color: theme.muted }]}>Peer public key (hex)</Text>
      <TextInput style={[styles.input, { color: theme.text, borderColor: theme.border }]}
        value={pub} onChangeText={setPub} placeholder="64 hex chars" placeholderTextColor={theme.muted} />
      <Text style={[styles.label, { color: theme.muted }]}>Peer host</Text>
      <TextInput style={[styles.input, { color: theme.text, borderColor: theme.border }]}
        value={host} onChangeText={setHost} placeholder="1.2.3.4" placeholderTextColor={theme.muted} />
      <Text style={[styles.label, { color: theme.muted }]}>Peer UDP port</Text>
      <TextInput style={[styles.input, { color: theme.text, borderColor: theme.border }]}
        value={port} onChangeText={setPort} keyboardType="number-pad" />
      <TouchableOpacity style={[styles.btn, { backgroundColor: theme.accent, marginTop: 24 }]} onPress={add}>
        <Text style={styles.btnText}>Initiate Handshake</Text>
      </TouchableOpacity>
    </ScrollView>
  );
}

function ChatScreen({ theme, peerId, peerName, messages, onSend, onBack }: any) {
  const [input, setInput] = useState('');
  const ref = React.useRef<ScrollView>(null);
  const send = () => { if (!input.trim()) return; onSend(input.trim()); setInput(''); };
  return (
    <View style={{ flex: 1 }}>
      <View style={[styles.header, { backgroundColor: theme.surface }]}>
        <TouchableOpacity onPress={onBack}><Text style={{ color: theme.accent }}>← Back</Text></TouchableOpacity>
        <View style={{ flex: 1, marginLeft: 12 }}>
          <Text style={{ color: theme.text, fontWeight: '700' }}>{peerName}</Text>
          <Text style={{ color: theme.muted, fontSize: 11 }}>{peerId}</Text>
        </View>
      </View>
      <ScrollView ref={ref} contentContainerStyle={{ padding: 16 }}
        onContentSizeChange={() => ref.current?.scrollToEnd({ animated: true })}>
        {messages.map((m: ChatMessage) => (
          <View key={m.messageId} style={[styles.bubble,
            { alignSelf: m.outgoing ? 'flex-end' : 'flex-start',
              backgroundColor: m.outgoing ? theme.accent : theme.surface }]}>
            <Text style={{ color: m.outgoing ? '#fff' : theme.text }}>{m.text}</Text>
            <Text style={{ color: m.outgoing ? '#ffffffaa' : theme.muted, fontSize: 10, marginTop: 4 }}>
              {new Date(m.timestamp).toLocaleTimeString()} · {m.status}
            </Text>
          </View>
        ))}
      </ScrollView>
      <View style={[styles.inputRow, { backgroundColor: theme.surface }]}>
        <TextInput style={[styles.chatInput, { color: theme.text }]} value={input}
          onChangeText={setInput} placeholder="Message" placeholderTextColor={theme.muted} multiline />
        <TouchableOpacity style={[styles.sendBtn, { backgroundColor: theme.accent }]} onPress={send}>
          <Text style={{ color: '#fff', fontWeight: '700' }}>Send</Text>
        </TouchableOpacity>
      </View>
    </View>
  );
}

function DiagnosticsScreen({ theme, onBack }: any) {
  const [data, setData] = useState<DiagnosticsInfo | null>(null);
  useEffect(() => {
    const load = async () => {
      try { setData(await D2D.getDiagnostics()); } catch {}
    };
    load(); const iv = setInterval(load, 2000); return () => clearInterval(iv);
  }, []);
  return (
    <ScrollView contentContainerStyle={{ padding: 20 }}>
      <TouchableOpacity onPress={onBack}><Text style={{ color: theme.accent }}>← Back</Text></TouchableOpacity>
      <Text style={[styles.h1, { color: theme.text }]}>Diagnostics</Text>
      {data && (
        <View style={[styles.card, { backgroundColor: theme.surface }]}>
          <Row l="Transport" v={data.transportRunning ? 'running' : 'stopped'} t={theme} />
          <Row l="Local UDP port" v={data.localPort.toString()} t={theme} />
          <Row l="Active peers" v={data.activePeers.toString()} t={theme} />
          <Row l="Sessions" v={data.sessions.length.toString()} t={theme} />
          {data.sessions.map((s, i) => (
            <View key={i} style={{ marginTop: 12, paddingTop: 12, borderTopWidth: 1, borderColor: theme.border }}>
              <Text style={{ color: theme.text, fontWeight: '700' }}>Session {String(s.sessionId).slice(0, 8)}</Text>
              <Row l="  Sent" v={s.sentSeq.toString()} t={theme} />
              <Row l="  Expected" v={s.recvExpected.toString()} t={theme} />
              <Row l="  Pending" v={s.pending.toString()} t={theme} />
              <Row l="  SRTT" v={`${s.srttMs.toFixed(1)} ms`} t={theme} />
              <Row l="  RTO" v={`${s.rtoMs} ms`} t={theme} />
            </View>
          ))}
        </View>
      )}
    </ScrollView>
  );
}
function Row({ l, v, t }: any) {
  return (<View style={{ flexDirection: 'row', justifyContent: 'space-between', paddingVertical: 4 }}>
    <Text style={{ color: t.muted }}>{l}</Text><Text style={{ color: t.text, fontWeight: '600' }}>{v}</Text>
  </View>);
}

const styles = StyleSheet.create({
  root: { flex: 1 },
  center: { flex: 1, alignItems: 'center', justifyContent: 'center', padding: 24 },
  h1: { fontSize: 24, fontWeight: '800', marginTop: 16, marginBottom: 16 },
  h2: { fontSize: 18, fontWeight: '700', marginTop: 24, marginBottom: 12 },
  label: { fontSize: 12, marginTop: 12, marginBottom: 4 },
  input: { borderWidth: 1, borderRadius: 8, padding: 12, fontSize: 16 },
  row: { flexDirection: 'row', alignItems: 'center' },
  btn: { padding: 14, borderRadius: 8, alignItems: 'center' },
  btnSmall: { padding: 10, borderRadius: 8, alignItems: 'center' },
  btnText: { color: '#fff', fontWeight: '700', fontSize: 16 },
  card: { padding: 16, borderRadius: 12 },
  dot: { width: 10, height: 10, borderRadius: 5 },
  contactRow: { flexDirection: 'row', alignItems: 'center', padding: 14, borderRadius: 10, marginTop: 8 },
  header: { flexDirection: 'row', alignItems: 'center', padding: 12 },
  bubble: { maxWidth: '80%', padding: 10, borderRadius: 12, marginVertical: 4 },
  inputRow: { flexDirection: 'row', padding: 8, alignItems: 'center' },
  chatInput: { flex: 1, padding: 10, maxHeight: 100 },
  sendBtn: { paddingHorizontal: 16, paddingVertical: 10, borderRadius: 8, marginLeft: 8 },
});
