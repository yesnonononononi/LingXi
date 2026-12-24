import test from 'node:test';
import assert from 'node:assert/strict';
import {
  MAX_RECENT_SSH_HOSTS,
  SSH_RECENT_HOSTS_STORAGE_KEY,
  filterSshConfigHosts,
  formatSshEndpoint,
  loadRecentSshHosts,
  recordRecentSshHost,
} from '../src/utils/sshRecentHosts';
import type {SshConfigHost} from '../src/services/sshHost';

function createMemoryStorage(initial?: Record<string, string>) {
  const map = new Map<string, string>(Object.entries(initial ?? {}));
  return {
    getItem: (key: string) => map.get(key) ?? null,
    setItem: (key: string, value: string) => {
      map.set(key, value);
    },
  };
}

test('recordRecentSshHost 按 updatedAt 倒序排列、忽略大小写去重并受上限截断', () => {
  const storage = createMemoryStorage();
  recordRecentSshHost('alt', null, {now: 100, storage});
  recordRecentSshHost('gpu-node', 'D:\\work\\ssh.config', {now: 200, storage});
  const afterUpdate = recordRecentSshHost('ALT', null, {now: 300, storage});

  assert.deepEqual(
    afterUpdate.map(item => ({target: item.target, updatedAt: item.updatedAt})),
    [
      {target: 'ALT', updatedAt: 300},
      {target: 'gpu-node', updatedAt: 200},
    ],
  );

  for (let i = 0; i < MAX_RECENT_SSH_HOSTS + 3; i += 1) {
    recordRecentSshHost(`host-${i}`, null, {now: 1000 + i, storage});
  }
  const capped = loadRecentSshHosts(storage);
  assert.equal(capped.length, MAX_RECENT_SSH_HOSTS);
  assert.equal(capped[0].target, `host-${MAX_RECENT_SSH_HOSTS + 2}`);
});

test('loadRecentSshHosts 对损坏 JSON 和非法条目安全降级', () => {
  const broken = createMemoryStorage({[SSH_RECENT_HOSTS_STORAGE_KEY]: '{broken'});
  assert.deepEqual(loadRecentSshHosts(broken), []);

  const mixed = createMemoryStorage({
    [SSH_RECENT_HOSTS_STORAGE_KEY]: JSON.stringify([
      {target: 'first', updatedAt: 10},
      {target: '', updatedAt: 20},
      {target: 'second', updatedAt: 30},
      null,
    ]),
  });
  assert.deepEqual(
    loadRecentSshHosts(mixed).map(item => item.target),
    ['second', 'first'],
  );
});

test('formatSshEndpoint 与 filterSshConfigHosts 行为正确', () => {
  const hosts: SshConfigHost[] = [
    {alias: 'alt', hostName: '10.0.12.8', user: 'ubuntu', port: 22, identityFiles: [], proxyJump: null},
    {alias: 'gpu-01', hostName: '192.168.1.45', user: 'root', port: 2222, identityFiles: [], proxyJump: 'jump'},
    {alias: 'bare', hostName: '10.0.0.1', user: null, port: 22, identityFiles: [], proxyJump: null},
  ];

  assert.equal(formatSshEndpoint(hosts[0]), 'ubuntu@10.0.12.8');
  assert.equal(formatSshEndpoint(hosts[1]), 'root@192.168.1.45:2222');
  assert.equal(formatSshEndpoint(hosts[2]), '10.0.0.1');

  assert.deepEqual(filterSshConfigHosts(hosts, 'GPU').map(h => h.alias), ['gpu-01']);
  assert.deepEqual(filterSshConfigHosts(hosts, 'ubuntu').map(h => h.alias), ['alt']);
  assert.deepEqual(filterSshConfigHosts(hosts, '10.0.0').map(h => h.alias), ['bare']);
});
