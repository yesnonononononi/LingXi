import test from 'node:test';
import assert from 'node:assert/strict';
import {resolveProjectPageInput} from '../src/composables/useProjectPagePreview';
import {normalizeDomainRule} from '../src/types/browserSettings';

test('resolveProjectPageInput 把 host:port 与域名补全为地址，关键词才走搜索', () => {
  const local = resolveProjectPageInput('localhost:3000/dashboard');
  assert.equal(local.ok, true);
  assert.equal(local.ok === true && local.url, 'http://localhost:3000/dashboard');

  assert.equal(resolveProjectPageInput('127.0.0.1:8080').ok, true);
  assert.equal(resolveProjectPageInput('[::1]:5173').ok, true);

  const domain = resolveProjectPageInput('example.com:8080/path');
  assert.equal(domain.ok, true);
  assert.equal(domain.ok === true && domain.url, 'https://example.com:8080/path');

  const bare = resolveProjectPageInput('example.com');
  assert.equal(bare.ok === true && bare.url, 'https://example.com/');
});

test('resolveProjectPageInput 仍拒绝非 http/https 协议与带凭据地址', () => {
  assert.deepEqual(resolveProjectPageInput('ftp://example.com/file'), {ok: false, reason: 'protocol'});
  assert.deepEqual(
    resolveProjectPageInput('https://user:pass@example.com/'),
    {ok: false, reason: 'credentials'},
  );
  assert.deepEqual(resolveProjectPageInput('   '), {ok: false, reason: 'empty'});
});

test('resolveProjectPageInput 关键词按配置的搜索引擎与自定义模板检索', () => {
  const bing = resolveProjectPageInput('小王八 测试');
  assert.equal(bing.ok, true);
  assert.match(bing.ok === true ? bing.url : '', /^https:\/\/www\.bing\.com\/search\?q=/);

  const custom = resolveProjectPageInput('kafka', {
    searchEngine: 'custom',
    customSearchUrl: 'https://search.internal/?q={q}',
  });
  assert.equal(custom.ok === true && custom.url, 'https://search.internal/?q=kafka');
});

test('normalizeDomainRule 与后端同口径：去协议/路径/端口/末尾点，保留通配前缀', () => {
  assert.equal(normalizeDomainRule(' Bank.Invalid./login?next=1 '), 'bank.invalid');
  assert.equal(normalizeDomainRule('https://*.corp.internal:8443/x'), '*.corp.internal');
  assert.equal(normalizeDomainRule('...'), null);
});
