import test from 'node:test';
import assert from 'node:assert/strict';
import {isBranchableTurn} from '../src/utils/turnStatus';

/**
 * 分叉按钮启用条件守卫。
 *
 * <p><b>钉住的用户可见契约：</b>能不能从某一轮分叉，只取决于**这一轮**是否已终结；
 * 会话里其他轮次在跑、或前端本地运行态与库不同步，都不得让已完成的历史轮次一起变灰。</p>
 *
 * <p>这是一条真实故障的回归：判据曾写成「会话是否在跑」（`isSending`），于是会话
 * 2125246226491396096 在 `runStatus=IDLE`、该轮 `COMPLETED` 的情况下按钮仍然置灰，
 * 用户根本无从分叉。断言全部走这一条纯函数，不渲染组件，避免用 SSR 假绿代替语义。</p>
 */

test('SBA-1 轮次已终结且身份到位时可以分叉', () => {
  for (const status of ['COMPLETED', 'FAILED', 'CANCELLED']) {
    assert.equal(isBranchableTurn('1001', status), true, `${status} 是终态，应当可分叉`);
  }
});

test('SBA-2 轮次未终结时不可分叉（复制到的是半轮历史）', () => {
  for (const status of ['ACCEPTED', 'RUNNING', 'WAITING', '']) {
    assert.equal(isBranchableTurn('1001', status), false, `${status || '空状态'} 不该允许分叉`);
  }
});

test('SBA-3 没有轮次身份时不可分叉，不拿会话身份顶替', () => {
  assert.equal(isBranchableTurn(null, 'COMPLETED'), false);
  assert.equal(isBranchableTurn(undefined, 'COMPLETED'), false);
  assert.equal(isBranchableTurn('', 'COMPLETED'), false);
});

test('SBA-4 判据不看会话运行态：已完成轮次在会话仍运行时照样可分叉', () => {
  // 这个用例专门防回归 —— 旧实现里 canBranch = 有轮次 && !isSending，
  // isSending 取「会话是否在跑」，同会话任意一轮在跑就把所有历史轮次连坐。
  assert.equal(isBranchableTurn('1001', 'COMPLETED'), true);
  assert.equal(isBranchableTurn('1001', 'RUNNING'), false, '正在跑的那一轮自己仍然不能分叉');
});
