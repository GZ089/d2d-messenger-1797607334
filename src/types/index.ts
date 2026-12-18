export interface Profile { deviceId: string; name: string; fingerprint: string; publicKeyHex: string; }
export interface Contact { deviceId: string; name: string; fingerprint: string; publicKeyHex: string; online: boolean; }
export interface ChatMessage { messageId: string; peerId: string; text: string; timestamp: number; outgoing: boolean; status: string; }
export interface DiagnosticsInfo {
  transportRunning: boolean; localPort: number; activePeers: number;
  sessions: Array<{ sessionId: number; sentSeq: number; recvExpected: number; pending: number; srttMs: number; rtoMs: number; }>;
}
