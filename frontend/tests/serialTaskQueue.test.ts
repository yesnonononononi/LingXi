import test from 'node:test';
import assert from 'node:assert/strict';
import {createSerialTaskQueue} from '../src/plugins/serialTaskQueue';

test('同一 key 的任务串行执行，不交叠', async () => {
  const queue = createSerialTaskQueue(() => undefined);
  const log: string[] = [];
  let release: () => void = () => undefined;
  const gate = new Promise<void>(resolve => {
    release = resolve;
  });

  queue.schedule('avatar', async () => {
    log.push('first-in');
    await gate;
    log.push('first-out');
  });
  queue.schedule('avatar', async () => {
    log.push('second-in');
  });

  await Promise.resolve();
  assert.deepEqual(log, ['first-in'], '第二个任务必须等第一个结束');
  release();
  await queue.drain('avatar');
  assert.deepEqual(log, ['first-in', 'first-out', 'second-in']);
});

test('运行期间连续到来的请求合并为一次（只跑最新快照）', async () => {
  const queue = createSerialTaskQueue(() => undefined);
  let runs = 0;
  let release: () => void = () => undefined;
  const gate = new Promise<void>(resolve => {
    release = resolve;
  });

  queue.schedule('avatar', async () => {
    runs += 1;
    if (runs === 1) await gate;
  });
  // 运行期间狂发：不该变成队列积压
  queue.schedule('avatar', async () => {
    runs += 1;
  });
  queue.schedule('avatar', async () => {
    runs += 1;
  });
  queue.schedule('avatar', async () => {
    runs += 1;
  });

  release();
  await queue.drain('avatar');
  assert.equal(runs, 2, '首轮 + 合并后的最后一轮');
});

test('任务抛错交给 onError，且不阻塞后续任务', async () => {
  const errors: unknown[] = [];
  const queue = createSerialTaskQueue(error => errors.push(error));
  const log: string[] = [];

  queue.schedule('avatar', async () => {
    throw new Error('后端没起来');
  });
  queue.schedule('avatar', async () => {
    log.push('ran');
  });
  await queue.drain('avatar');

  assert.equal(errors.length, 1);
  assert.match(String((errors[0] as Error).message), /后端没起来/);
  assert.deepEqual(log, ['ran']);
});

test('不同 key 互不阻塞', async () => {
  const queue = createSerialTaskQueue(() => undefined);
  const log: string[] = [];
  let release: () => void = () => undefined;
  const gate = new Promise<void>(resolve => {
    release = resolve;
  });

  queue.schedule('avatar', async () => {
    await gate;
    log.push('avatar');
  });
  queue.schedule('terminal', async () => {
    log.push('terminal');
  });
  await queue.drain('terminal');
  assert.deepEqual(log, ['terminal'], '别的插件不该被桌面宠的慢任务拖住');
  release();
  await queue.drainAll();
  assert.deepEqual(log, ['terminal', 'avatar']);
});
