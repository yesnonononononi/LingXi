/**
 * `lx pair` 与凭证自举的契约：接入写台账、之后靠私钥握手换令牌。
 *
 * <p>后端是按 `/remote/*` 真实契约搭的假服务，验签用 Node 的 Ed25519 复算，
 * 所以签名原文的分段与域前缀一旦改动，这个用例会先红。</p>
 */
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { createPrivateKey, createPublicKey, generateKeyPairSync, verify } from 'node:crypto';
import { createServer } from 'node:http';
import { mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { test } from 'node:test';

const CLI_ENTRY = fileURLToPath(new URL('../dist/index.js', import.meta.url));
const INSTANCE_ID = 'inst-pair-test';
const BACKEND_FINGERPRINT = 'SHA256:pair-test-fingerprint';
const ACCESS_CODE = '654321';

/** 跑一次 CLI 并收结果；不能用 spawnSync —— 假后端在本进程里，阻塞事件循环会互相等死。 */
function runCli(args, env) {
  return new Promise((done) => {
    const child = spawn(process.execPath, [CLI_ENTRY, ...args], { env });
    let stdout = '';
    let stderr = '';
    child.stdout.on('data', (chunk) => (stdout += chunk));
    child.stderr.on('data', (chunk) => (stderr += chunk));
    child.on('exit', (status) => done({ status, stdout, stderr }));
  });
}

function startFakeBackend() {
  const state = { publicKey: null, authHeaders: [], bootstrapBody: null };
  const json = (res, data) => {
    res.writeHead(200, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({ code: 1, data }));
  };
  const readBody = (req) =>
    new Promise((ready) => {
      const chunks = [];
      req.on('data', (chunk) => chunks.push(chunk));
      req.on('end', () => ready(chunks.length ? JSON.parse(Buffer.concat(chunks).toString('utf8')) : {}));
    });

  const server = createServer(async (req, res) => {
    const url = new URL(req.url ?? '/', 'http://127.0.0.1');
    state.authHeaders.push(req.headers.authorization ?? null);

    if (req.method === 'GET' && url.pathname === '/remote/identity') {
      json(res, { instanceId: INSTANCE_ID, fingerprint: BACKEND_FINGERPRINT, hostId: null });
      return;
    }
    if (req.method === 'POST' && url.pathname === '/remote/bootstrap') {
      const body = await readBody(req);
      state.bootstrapBody = body;
      if (body.code !== ACCESS_CODE) {
        json(res, null);
        return;
      }
      state.publicKey = body.publicKey;
      json(res, {
        instanceId: INSTANCE_ID,
        fingerprint: BACKEND_FINGERPRINT,
        deviceId: 'dev-1',
        name: body.deviceName,
        kind: body.kind,
        deviceFingerprint: 'SHA256:device-test',
        token: 'tok-bootstrap',
        expiresInSeconds: 3600,
      });
      return;
    }
    if (req.method === 'POST' && url.pathname === '/remote/auth/challenge') {
      await readBody(req);
      json(res, { challenge: 'challenge-text', expiresAt: new Date(Date.now() + 60_000).toISOString() });
      return;
    }
    if (req.method === 'POST' && url.pathname === '/remote/auth/token') {
      const body = await readBody(req);
      const payload = ['lingxi-auth-v1', INSTANCE_ID, BACKEND_FINGERPRINT, body.deviceId, body.challenge].join('\n');
      const key = createPublicKey({ key: Buffer.from(state.publicKey ?? '', 'base64'), format: 'der', type: 'spki' });
      const verified = verify(null, Buffer.from(payload, 'utf8'), key, Buffer.from(body.signature, 'base64'));
      if (!verified) {
        res.writeHead(500, { 'Content-Type': 'application/json' });
        res.end(JSON.stringify({ code: 500, errMsg: '签名与握手原文不符' }));
        return;
      }
      json(res, { token: 'tok-handshake', expiresInSeconds: 3600 });
      return;
    }
    if (req.method === 'GET' && url.pathname === '/sessions') {
      // 后端除 4 个匿名端点外统一 Bearer 鉴权，回环也不豁免。
      if (!req.headers.authorization) {
        res.writeHead(401, { 'Content-Type': 'application/json' });
        res.end(JSON.stringify({ code: 401, errMsg: '缺少凭证' }));
        return;
      }
      json(res, []);
      return;
    }
    res.writeHead(404, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({ code: 404, errMsg: `未知路径 ${req.method} ${url.pathname}` }));
  });

  return new Promise((ready) =>
    server.listen(0, '127.0.0.1', () =>
      ready({
        baseUrl: `http://127.0.0.1:${server.address().port}`,
        state,
        close: () =>
          new Promise((done) => {
            server.closeAllConnections?.();
            server.close(done);
          }),
      }),
    ),
  );
}

test('lx pair 落盘设备身份与台账，之后 lx status 靠握手自带令牌', async () => {
  const backend = await startFakeBackend();
  const identityDir = mkdtempSync(join(tmpdir(), 'lx-pair-'));
  const env = { ...process.env, LINGXI_REMOTE_IDENTITY_DIR: identityDir };
  try {
    const pair = await runCli(
      ['pair', '--code', ACCESS_CODE, '--name', 'pair-test-rig', '--kind', 'DESKTOP', '--url', backend.baseUrl],
      env,
    );
    assert.equal(pair.status, 0, pair.stderr);
    assert.match(pair.stdout, /dev-1/);

    assert.deepEqual(backend.state.bootstrapBody, {
      code: ACCESS_CODE,
      deviceName: 'pair-test-rig',
      kind: 'DESKTOP',
      publicKey: backend.state.bootstrapBody.publicKey,
    });

    const identity = JSON.parse(readFileSync(join(identityDir, 'identity.json'), 'utf8'));
    const derivedPublicKey = createPublicKey(
      createPrivateKey({ key: Buffer.from(identity.privateKey, 'base64'), format: 'der', type: 'pkcs8' }),
    )
      .export({ type: 'spki', format: 'der' })
      .toString('base64');
    assert.equal(identity.publicKey, derivedPublicKey);
    assert.equal(identity.publicKey, backend.state.bootstrapBody.publicKey);

    const ledger = JSON.parse(readFileSync(join(identityDir, 'backends.json'), 'utf8'));
    assert.equal(ledger.entries.length, 1);
    assert.equal(ledger.entries[0].instanceId, INSTANCE_ID);
    assert.equal(ledger.entries[0].deviceId, 'dev-1');
    assert.equal(ledger.entries[0].fingerprint, BACKEND_FINGERPRINT);
    assert.equal(ledger.entries[0].baseUrl, backend.baseUrl);
    assert.equal(ledger.entries[0].token, undefined, '台账不落盘令牌');

    const status = await runCli(['status', '--url', backend.baseUrl], env);
    assert.equal(status.status, 0, status.stderr);
    assert.match(status.stdout, /^OK /);
    assert.equal(backend.state.authHeaders.at(-1), 'Bearer tok-handshake', `握手没换到令牌，stderr:\n${status.stderr}`);
  } finally {
    await backend.close();
    rmSync(identityDir, { recursive: true, force: true });
  }
});

test('身份文件只有私钥时导出公钥复用，不重新生成密钥', async () => {
  const backend = await startFakeBackend();
  const identityDir = mkdtempSync(join(tmpdir(), 'lx-pair-'));
  const env = { ...process.env, LINGXI_REMOTE_IDENTITY_DIR: identityDir };
  try {
    const existing = generateKeyPairSync('ed25519');
    const privateKey = existing.privateKey.export({ type: 'pkcs8', format: 'der' }).toString('base64');
    writeFileSync(join(identityDir, 'identity.json'), JSON.stringify({ version: 1, privateKey }), 'utf8');

    const pair = await runCli(['pair', '--code', ACCESS_CODE, '--url', backend.baseUrl], env);
    assert.equal(pair.status, 0, pair.stderr);

    const expectedPublicKey = createPublicKey(existing.privateKey)
      .export({ type: 'spki', format: 'der' })
      .toString('base64');
    assert.equal(backend.state.bootstrapBody.publicKey, expectedPublicKey);
    const stored = JSON.parse(readFileSync(join(identityDir, 'identity.json'), 'utf8'));
    assert.equal(stored.privateKey, privateKey, '已有私钥应原样复用');
  } finally {
    await backend.close();
    rmSync(identityDir, { recursive: true, force: true });
  }
});

test('未接入时不自己造身份，只提示先执行 lx pair', async () => {
  const backend = await startFakeBackend();
  const identityDir = mkdtempSync(join(tmpdir(), 'lx-pair-'));
  const env = { ...process.env, LINGXI_REMOTE_IDENTITY_DIR: identityDir };
  try {
    const status = await runCli(['status', '--url', backend.baseUrl], env);
    assert.equal(status.status, 1, '没凭证的正常结局是 401 退出，而不是静默成功');
    assert.match(status.stderr, /lx pair --code/);
    assert.equal(backend.state.authHeaders.at(-1), null, '没有台账时不该带凭证发请求');
    assert.deepEqual(readdirSync(identityDir), [], '未接入不应凭空生成身份或台账');
  } finally {
    await backend.close();
    rmSync(identityDir, { recursive: true, force: true });
  }
});
