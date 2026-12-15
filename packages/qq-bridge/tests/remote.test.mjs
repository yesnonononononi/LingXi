import test from 'node:test';
import assert from 'node:assert/strict';
import { createPublicKey, verify } from 'node:crypto';
import { createIdentity, handshakeText, signText, HANDSHAKE_PREFIX } from '../src/remote.mjs';

test('握手原文：四行固定顺序，与后端协议一致', () => {
  const text = handshakeText({
    instanceId: 'inst-1',
    fingerprint: 'SHA256:abc',
    deviceId: 'mobile-1',
    challenge: 'chal-1',
  });
  assert.equal(text, `${HANDSHAKE_PREFIX}\ninst-1\nSHA256:abc\nmobile-1\nchal-1`);
});

test('设备身份的公钥是 X.509 DER 的 Base64，可被 Node 解回 Ed25519 公钥', () => {
  const identity = createIdentity();
  const publicKey = createPublicKey({
    key: Buffer.from(identity.publicKey, 'base64'),
    format: 'der',
    type: 'spki',
  });
  assert.equal(publicKey.asymmetricKeyType, 'ed25519');
});

test('签名可被公钥验过', () => {
  const identity = createIdentity();
  const text = handshakeText({ instanceId: 'i', fingerprint: 'f', deviceId: 'd', challenge: 'c' });
  const signature = signText(identity, text);
  const publicKey = createPublicKey({
    key: Buffer.from(identity.publicKey, 'base64'),
    format: 'der',
    type: 'spki',
  });
  assert.equal(verify(null, Buffer.from(text, 'utf8'), publicKey, Buffer.from(signature, 'base64')), true);
  assert.equal(verify(null, Buffer.from(`${text}x`, 'utf8'), publicKey, Buffer.from(signature, 'base64')), false);
});
