import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import {
  buildSafeTransferFileName,
  decodeTransferQrPayload,
  encodeTransferQrPayload,
  formatTransferBytes,
  formatTransferEta,
  formatTransferSpeed,
  generateSessionToken,
  isValidIpv4
} from './transferLogic';

describe('transferLogic', () => {
  it('encodes and decodes ASTF1 QR payloads matching Android protocol', () => {
    const token = generateSessionToken(18);
    const payload = {
      v: 1 as const,
      role: 'SENDER' as const,
      mode: 'HOTSPOT' as const,
      ip: '192.168.43.1',
      port: 45880,
      token,
      ssid: 'Animstream_AP',
      password: 'secretpassword',
      deviceName: 'Pixel'
    };

    const encoded = encodeTransferQrPayload(payload);
    assert.ok(encoded.startsWith('ASTF1|'));

    const decoded = decodeTransferQrPayload(encoded);
    assert.deepEqual(decoded, payload);
  });

  it('rejects malformed or unsafe QR payloads', () => {
    assert.equal(decodeTransferQrPayload('http://evil.example/file'), null);
    assert.equal(decodeTransferQrPayload('ASTF1|not-valid-base64!!!'), null);
    assert.equal(
      decodeTransferQrPayload(
        encodeTransferQrPayload({
          v: 1,
          role: 'SENDER',
          mode: 'HOTSPOT',
          ip: '999.999.1.1',
          port: 45880,
          token: 'short'
        })
      ),
      null
    );
    assert.equal(isValidIpv4('192.168.1.42'), true);
    assert.equal(isValidIpv4('127.0.0.1;rm -rf'), false);
  });

  it('sanitizes filenames against path traversal and unsafe extensions', () => {
    assert.equal(buildSafeTransferFileName('../../bleach::S1E1', 'MP4'), '______bleach__S1E1.mp4');
    assert.equal(buildSafeTransferFileName('naruto::S2E3', 'exe'), 'naruto__S2E3.mp4');
    assert.equal(buildSafeTransferFileName('one_piece::S1E1', 'ts'), 'one_piece__S1E1.ts');
  });

  it('formats sizes, transfer speeds, and ETA cleanly', () => {
    assert.equal(formatTransferBytes(0), '0 o');
    assert.equal(formatTransferBytes(2 * 1024 * 1024), '2.0 Mo');
    assert.equal(formatTransferBytes(1.5 * 1024 * 1024 * 1024), '1.50 Go');
    assert.equal(formatTransferSpeed(12 * 1024 * 1024), '12.0 Mo/s');
    assert.equal(formatTransferSpeed(512 * 1024), '512 Ko/s');
    assert.equal(formatTransferEta(45), '45s');
    assert.equal(formatTransferEta(125), '2m 05s');
  });
});
