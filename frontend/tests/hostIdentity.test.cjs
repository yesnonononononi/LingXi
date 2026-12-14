const test = require('node:test');
const assert = require('node:assert');

const {fingerprint, isLocalBackend, localHostId, clearBackendCache} = require('../electron/host-identity.cjs');

/**
 * 同机判据：客户端与后端各自算同一台机器的标识。
 *
 * <p>固定向量必须与 `com.summit.dp.shared.host.HostIdentityTest#fingerprintMatchesSharedVector`
 * 一致，否则本机用户会静默掉进云端模式。</p>
 */
test('fingerprint 与后端使用同一算法', () => {
  assert.strictEqual(fingerprint('3f2504e0-4f89-11d3-9a0c-0305e82c3301'), 'd1bfaf4aff653cb2');
  assert.strictEqual(fingerprint('  3f2504e0-4f89-11d3-9a0c-0305e82c3301  '), 'd1bfaf4aff653cb2');
});

test('本机标识是 16 位小写十六进制或明确取不到', async () => {
  const id = await localHostId();
  if (id !== null) {
    assert.match(id, /^[0-9a-f]{16}$/);
  }
});

test('后端身份取不到时按云端处理', async () => {
  clearBackendCache();
  // 回环上一个没人监听的端口：判据必须返回 false，而不是抛错或猜成同机。
  assert.strictEqual(await isLocalBackend('http://127.0.0.1:1/'), false);
});
