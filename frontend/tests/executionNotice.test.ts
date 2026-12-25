/**
 * 「工作了 …」正下方终态说明行的判定（执行已取消 / 失败原因）。
 *
 * <p>文案真值以 i18n 字典为准，断言按 key 取当前语言，不硬编码某一语言。</p>
 */
import test from 'node:test';
import assert from 'node:assert/strict';
import {resolveExecutionNotice, type ExecutionNoticeState} from '../src/utils/executionNotice';
import {t} from '../src/i18n';

const notice = (state: Partial<ExecutionNoticeState>) =>
  resolveExecutionNotice({status: '', errorReason: '', ...state});

test('取消轮：轮次状态与气泡标记都能立起「执行已取消」', () => {
  // 变异：删掉 cancelled 标记分支 → 轮次摘要还没到的取消轮不出这一行，本测试红
  assert.deepEqual(notice({status: 'CANCELLED'}),
    {text: t('chat.message.executionCancelled'), failed: false});
  assert.deepEqual(notice({cancelled: true}),
    {text: t('chat.message.executionCancelled'), failed: false});
});

test('失败轮：展示原因全文，缺原因回落「执行失败」', () => {
  // 变异：把 errorReason 写死成固定文案 → 真实失败原因看不见，本测试红
  assert.deepEqual(notice({status: 'FAILED', errorReason: ' 模型接口返回 400 '}),
    {text: '模型接口返回 400', failed: true});
  assert.deepEqual(notice({failed: true}),
    {text: t('chat.message.executionFailed'), failed: true});
});

test('非取消 / 非失败：不出现这一行', () => {
  for (const status of ['', 'ACCEPTED', 'RUNNING', 'WAITING', 'COMPLETED']) {
    assert.equal(notice({status}), null, `${status} 不得出现终态说明行`);
  }
});
