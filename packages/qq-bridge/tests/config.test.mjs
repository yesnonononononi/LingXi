import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { loadConfig } from '../src/config.mjs';

const base = (sessions) => ({
  lingxi: { baseUrl: 'http://127.0.0.1:8088', pairingCode: '' },
  onebot: { wsUrl: 'ws://127.0.0.1:3001', selfId: 1000000000 },
  access: { allowUsers: [1001], allowGroups: [] },
  sessions,
});

function load(raw) {
  const dir = mkdtempSync(join(tmpdir(), 'qq-bridge-config-'));
  const file = join(dir, 'config.json');
  writeFileSync(file, JSON.stringify(raw));
  return loadConfig(file);
}

test('工作空间 id 按字符串传递，供雪花 id 原样传给后端', () => {
  const config = load(base({ defaultWorkspaceId: '2132659987412021249' }));
  assert.equal(config.sessions.defaultWorkspaceId, '2132659987412021249');
});

test('工作空间 id 写成超出安全范围的数字时报错，不静默用错 id', () => {
  assert.throws(
    () => load(base({ defaultWorkspaceId: 2132659987412021249 })),
    /必须写成字符串/,
  );
});
