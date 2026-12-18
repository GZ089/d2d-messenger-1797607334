import { NativeModules, NativeEventEmitter } from 'react-native';
import type { Profile, DiagnosticsInfo, ChatMessage } from '../types';

const { D2DModule } = NativeModules;
if (!D2DModule) console.warn('D2DModule native module missing');
const emitter = new NativeEventEmitter(D2DModule);

export const D2D = {
  generateDeviceId: (): Promise<string> => D2DModule.generateDeviceId(),
  initProfile: (name: string, deviceId: string): Promise<Profile> => D2DModule.initProfile(name, deviceId),
  getProfile: (): Promise<Profile | null> => D2DModule.getProfile(),
  startTransport: (): Promise<{ running: boolean; localPort: number }> => D2DModule.startTransport(),
  stopTransport: (): Promise<boolean> => D2DModule.stopTransport(),
  initiateHandshake: (peerId: string, peerPublicKeyHex: string, peerHost: string, peerPort: number) =>
    D2DModule.initiateHandshake(peerId, peerPublicKeyHex, peerHost, peerPort),
  sendMessage: (peerId: string, messageId: string, text: string) =>
    D2DModule.sendMessage(peerId, messageId, text),
  startFileTransfer: (peerId: string, transferId: string, filePath: string) =>
    D2DModule.startFileTransfer(peerId, transferId, filePath),
  getDiagnostics: (): Promise<DiagnosticsInfo> => D2DModule.getDiagnostics(),
  onMessage: (cb: (m: any) => void) => emitter.addListener('onMessage', cb),
  onPeerStatus: (cb: (s: any) => void) => emitter.addListener('onPeerStatus', cb),
  onFileIncoming: (cb: (f: any) => void) => emitter.addListener('onFileIncoming', cb),
};
