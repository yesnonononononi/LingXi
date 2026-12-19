import test from 'node:test';
import assert from 'node:assert/strict';
import {resolveContextRingDash, resolveContextUsageRatio, resolveContextUsageText, resolveContextUsageTip, resolveContextUsageWindow} from '../src/views/chat/contextUsagePresentation';
import {setPreference} from '../src/i18n';

setPreference('zh-CN');

test('沿用输入区的百分比、K 单位和上下文文案', () => {
  assert.equal(resolveContextUsageText({ usedTokens: 203200, maxTokens: 258000 }), '78.8% · 203.2K / 258.0K 上下文已使用');
  assert.equal(resolveContextUsageText({ usedTokens: 800, maxTokens: 1000 }), '80.0% · 800 / 1.0K 上下文已使用');
});

test('未采集时隐藏，缺少窗口上限时不编造分母和比例', () => {
  for (const usage of [undefined, null, {}, { usedTokens: 0 }]) assert.equal(resolveContextUsageText(usage), '');
  assert.equal(resolveContextUsageText({ usedTokens: 1200 }), '1.2K 上下文已使用');
});

test('浮层文案永不为空：未采集给占位，已采集沿用同一口径', () => {
  for (const usage of [undefined, null, {}, { usedTokens: 0 }]) {
    const tip = resolveContextUsageTip(usage);
    assert.notEqual(tip, '');
    assert.match(tip, /待采集/);
  }
  assert.equal(resolveContextUsageTip({ usedTokens: 800, maxTokens: 1000 }), '80.0% · 800 / 1.0K 上下文已使用');
  assert.match(resolveContextUsageTip({ usedTokens: 1000, maxTokens: 2000, phase: 'SQUEEZE_STARTED', band: 'SUMMARY' }), /压缩/);
});

test('深度压缩显示压缩中，本地剪枝不闪烁压缩标签', () => {
  const usage = { usedTokens: 1000, maxTokens: 2000, phase: 'SQUEEZE_STARTED', band: 'SUMMARY' };
  assert.match(resolveContextUsageText(usage), /压缩/);
  assert.doesNotMatch(resolveContextUsageText({ ...usage, band: 'PRUNE' }), /压缩/);
});

test('圆环与既有半径一致，超限文案保留真实比例但绘图封顶', () => {
  const circumference = 2 * Math.PI * 6;
  assert.equal(resolveContextRingDash({ usedTokens: 1000, maxTokens: 2000 }), `${circumference / 2} ${circumference / 2}`);
  assert.equal(resolveContextRingDash({ usedTokens: 3000, maxTokens: 2000 }), `${circumference} 0`);
  assert.match(resolveContextUsageText({ usedTokens: 3000, maxTokens: 2000 }), /^150.0%/);
  assert.equal(resolveContextRingDash(undefined), `0 ${circumference}`);
});

test('切换上下文窗口档位后按当前档位重算分母与占比，不沿用旧窗口', () => {
  const usage = { usedTokens: 1000, maxTokens: 2000, ratio: 0.5, phase: 'SQUEEZE_STARTED', band: 'SUMMARY' };
  const widened = resolveContextUsageWindow(usage, 1024 * 1024);
  assert.equal(widened.maxTokens, 1024 * 1024);
  assert.equal(widened.ratio, 1000 / (1024 * 1024));
  // 压缩标记原样保留，环的分母不再用事件自带的旧窗口
  assert.equal(widened.phase, 'SQUEEZE_STARTED');
  assert.equal(widened.band, 'SUMMARY');
  // 未采集用量时不编造占比；档位缺失时原样返回
  assert.equal(resolveContextUsageWindow({ usedTokens: 0, maxTokens: 2000 }, 300 * 1024).ratio, null);
  assert.deepEqual(resolveContextUsageWindow(usage, undefined), usage);
});

test('resolveContextUsageRatio 解析比例、优先 ratio 并钳制至 [0, 1]', () => {
  assert.equal(resolveContextUsageRatio(undefined), 0);
  assert.equal(resolveContextUsageRatio(null), 0);
  assert.equal(resolveContextUsageRatio({}), 0);
  assert.equal(resolveContextUsageRatio({ usedTokens: 1000, maxTokens: 2000 }), 0.5);
  assert.equal(resolveContextUsageRatio({ usedTokens: 1000, maxTokens: 2000, ratio: 0.75 }), 0.75);
  assert.equal(resolveContextUsageRatio({ usedTokens: 3000, maxTokens: 2000 }), 1);
  assert.equal(resolveContextUsageRatio({ usedTokens: 100, maxTokens: 2000, ratio: -0.2 }), 0);
  assert.equal(resolveContextUsageRatio({ usedTokens: 100, maxTokens: 2000, ratio: Number.NaN }), 0);
});
