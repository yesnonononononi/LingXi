/**
 * 更新签名双端契约测试。
 *
 * <p>交叉验证发布侧 `scripts/sign-update.mjs` 与 Rust 宿主侧 `src-tauri/src/updater.rs`：
 * 1. 两端 `buildSignaturePayload` / `build_signature_payload` 的字段顺序、键名与换行格式逐字节一致；
 * 2. 两端对 `forceupdate` 的布尔归一口径一致（仅 `'true'` / `'1'` 为真）；
 * 3. `updater.rs` 在缺少签名时默认 fail-closed（拒绝更新），仅非打包开发态且显式设置环境变量才放行；
 * 4. `updater.rs` 内置的 Ed25519 SPKI 公钥可被 Node `crypto.createPublicKey` 正确解析。</p>
 */
const {test, describe} = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');

const FRONTEND_ROOT = path.resolve(__dirname, '..');
const SIGN_SCRIPT_PATH = path.join(FRONTEND_ROOT, 'scripts', 'sign-update.mjs');
const UPDATER_RS_PATH = path.join(FRONTEND_ROOT, 'src-tauri', 'src', 'updater.rs');

describe('更新签名双端契约（sign-update.mjs ↔ updater.rs）', () => {
  const signSource = fs.readFileSync(SIGN_SCRIPT_PATH, 'utf8');
  const updaterSource = fs.readFileSync(UPDATER_RS_PATH, 'utf8');

  test('两端签名载荷字段顺序、键名与分隔符逐字节一致', () => {
    const jsMatch = /function buildSignaturePayload[\s\S]*?return \[([\s\S]*?)\]\.join\('\\n'\);/.exec(signSource);
    assert.ok(jsMatch, 'sign-update.mjs 中未找到 buildSignaturePayload');
    const jsFields = [...jsMatch[1].matchAll(/`([a-zA-Z0-9_]+)=/g)].map(m => m[1]);

    const rsMatch = /fn build_signature_payload\([\s\S]*?format!\(\s*"([^"]+)"/.exec(updaterSource);
    assert.ok(rsMatch, 'updater.rs 中未找到 build_signature_payload');
    const rsFields = rsMatch[1]
      .split('\\n')
      .map(line => line.split('=')[0]);

    assert.deepEqual(jsFields, ['version', 'sha512', 'forceupdate', 'minSupportedVersion']);
    assert.deepEqual(rsFields, jsFields, 'Rust 与 JS 的签名载荷字段顺序或键名不一致');
  });

  test('两端对 forceupdate 的布尔归一口径一致', () => {
    assert.match(
      signSource,
      /forceupdate === true \|\| forceupdate === 'true' \|\| forceupdate === '1'/,
      'sign-update.mjs 缺少 forceupdate 布尔归一',
    );
    assert.match(
      updaterSource,
      /let forceupdate = force_raw == "true" \|\| force_raw == "1";/,
      'updater.rs 缺少对应的 forceupdate 布尔归一',
    );
  });

  test('updater.rs 缺少签名时默认 fail-closed 拒绝更新', () => {
    const verifyBlock = /fn verify_claim\([\s\S]*?^}/m.exec(updaterSource)?.[0] ?? '';
    assert.ok(verifyBlock.length > 0, 'updater.rs 中未找到 verify_claim');
    assert.match(
      verifyBlock,
      /return Err\("更新声明缺少 Ed25519 签名，已拒绝更新"\.to_string\(\)\);/,
      'verify_claim 缺少无签名拒绝分支（fail-closed）',
    );
    assert.match(
      verifyBlock,
      /!crate::user_data::is_packaged\(\)/,
      '开发态跳过无签名验签必须受 !is_packaged() 约束',
    );
  });

  test('updater.rs 内置的 Ed25519 公钥为合法 SPKI PEM', () => {
    const pemMatch = /const UPDATE_PUBLIC_KEY_PEM:\s*&str\s*=\s*"([^"]+)";/.exec(updaterSource);
    assert.ok(pemMatch, 'updater.rs 中未找到 UPDATE_PUBLIC_KEY_PEM');
    const pem = pemMatch[1].replace(/\\n/g, '\n');
    const key = crypto.createPublicKey(pem);
    assert.equal(key.asymmetricKeyType, 'ed25519', '内置更新公钥必须是 Ed25519');
  });

  test('Java 侧 BundleSignatureVerifier 内置公钥与 updater.rs 逐字一致', () => {
    const rustPem = /const UPDATE_PUBLIC_KEY_PEM:\s*&str\s*=\s*"([^"]+)";/.exec(updaterSource)?.[1];
    assert.ok(rustPem, 'updater.rs 缺少 UPDATE_PUBLIC_KEY_PEM');
    const verifierSource = fs.readFileSync(
      path.join(FRONTEND_ROOT, '..', 'src', 'main', 'java', 'com', 'summit', 'lx', 'ssh', 'infrastructure', 'BundleSignatureVerifier.java'),
      'utf8',
    );
    const javaPem = /static final String BUNDLE_PUBLIC_KEY_PEM\s*=\s*"([^"]+)";/.exec(verifierSource)?.[1];
    assert.ok(javaPem, 'BundleSignatureVerifier.java 缺少 BUNDLE_PUBLIC_KEY_PEM');
    assert.equal(javaPem, rustPem, 'Rust 与 Java 的 Ed25519 发布公钥必须逐字一致');
  });
});
