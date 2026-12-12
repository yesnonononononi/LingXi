import test from 'node:test';
import assert from 'node:assert/strict';
import {ApiError, describeKind, resolveUserFacingMessage} from '../src/services/interceptor';

/**
 * 失败文案的唯一判定点。
 *
 * <p>契约：后端 `Result.errMsg` 就是面向用户的错误文案，由全局异常 handler 按 `e.getMessage()`
 * 赋值。前端只做两件事：有 errMsg 就原样渲染，没有才按 HTTP 状态兜底。
 * 判据是「有没有文案」，不是「文案长得像不像中文」——后者会让改一句措辞就静默改变行为。</p>
 */

test('后端中文业务文案原样回显', () => {
  const error = new ApiError('forbidden', describeKind('forbidden'), {
    status: 403,
    rawMessage: '会话仍在执行中，请先停止后再删除',
  });

  assert.equal(resolveUserFacingMessage(error, '兜底文案'), '会话仍在执行中，请先停止后再删除');
});

test('英文 errMsg 同样原样渲染，不按语言猜测可展示性', () => {
  const error = new ApiError('business', describeKind('business'), {
    rawMessage: 'Model not found: gemini-2.5-flash',
  });

  assert.equal(resolveUserFacingMessage(error, '兜底文案'), 'Model not found: gemini-2.5-flash');
});

test('没有 rawMessage 时用分类文案', () => {
  const error = new ApiError('network', describeKind('network'));

  assert.equal(resolveUserFacingMessage(error, '兜底文案'), describeKind('network'));
});

test('非 ApiError（前端自身抛错）一律用调用方兜底，不把内部 message 甩给用户', () => {
  assert.equal(resolveUserFacingMessage(new Error('Cannot read properties of undefined'), '兜底文案'), '兜底文案');
  assert.equal(resolveUserFacingMessage(undefined, '兜底文案'), '兜底文案');
  assert.equal(resolveUserFacingMessage('boom', '兜底文案'), '兜底文案');
});
