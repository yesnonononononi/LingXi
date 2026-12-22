/**
 * 首屏后端就绪门控。
 *
 * <p>缺陷：后端异步冷启动，前端挂载即并发请求，首轮请求全打进还没监听的端口，
 * 落成「会话数据加载失败」且没有自愈。判据只能是后端自己的 {@code /startup/ready} 探针，
 * 宿主只回答「为什么还没就绪」。</p>
 */
import test from 'node:test';
import assert from 'node:assert/strict';
import {effectScope} from 'vue';
import {
  useBackendBootGate,
  type BackendBootGateDeps,
} from '../src/composables/useBackendBootGate';

const HOST_ORIGIN = 'http://127.0.0.1:8088';

function makeGate(overrides: Partial<BackendBootGateDeps> = {}) {
  const scope = effectScope();
  const gate = scope.run(() =>
    useBackendBootGate({
      managedOrigin: () => HOST_ORIGIN,
      probeReady: async () => false,
      readReport: async () => ({phase: 'starting'}),
      restartHost: async () => true,
      pollIntervalMs: 1,
      ...overrides,
    }),
  );
  assert.ok(gate, '门控必须在 effectScope 内创建');
  return {gate, dispose: () => scope.stop()};
}

async function waitFor(predicate: () => boolean, timeoutMs = 1000): Promise<void> {
  const deadline = Date.now() + timeoutMs;
  while (!predicate()) {
    if (Date.now() > deadline) throw new Error('等待门控结论超时');
    await new Promise(resolve => setTimeout(resolve, 2));
  }
}

test('探针放行即开门，不再向宿主追问失败归因', async () => {
  let reportCalls = 0;
  const {gate, dispose} = makeGate({
    probeReady: async () => true,
    readReport: async () => {
      reportCalls += 1;
      return {phase: 'starting'};
    },
  });
  try {
    await waitFor(() => gate.phase.value === 'ready');
    assert.equal(reportCalls, 0, '探针已放行时不该再看宿主归因');
  } finally {
    dispose();
  }
});

test('宿主报失败时收敛成失败态，并带上可映射的归因码', async () => {
  const {gate, dispose} = makeGate({
    readReport: async () => ({phase: 'failed', reason: 'portBusy'}),
  });
  try {
    await waitFor(() => gate.phase.value === 'failed');
    assert.equal(gate.failure.value, 'portBusy');
  } finally {
    dispose();
  }
});

test('宿主不托管（开发态）直接放行，不把用户按在启动画面上', async () => {
  const {gate, dispose} = makeGate({
    readReport: async () => ({phase: 'unmanaged'}),
  });
  try {
    await waitFor(() => gate.phase.value === 'ready');
  } finally {
    dispose();
  }
});

test('当前后端不在本机托管（远程地址）时连探都不探', async () => {
  let probeCalls = 0;
  const {gate, dispose} = makeGate({
    managedOrigin: () => null,
    probeReady: async () => {
      probeCalls += 1;
      return false;
    },
    readReport: async () => null,
  });
  try {
    await waitFor(() => gate.phase.value === 'ready');
    assert.equal(probeCalls, 0, '不归宿主托管的后端不该被门控拦下');
  } finally {
    dispose();
  }
});

test('启动中不抢跑：探针与归因都没说就绪时停在启动画面', async () => {
  let ready = false;
  const {gate, dispose} = makeGate({
    probeReady: async () => ready,
    readReport: async () => (ready ? {phase: 'ready'} : {phase: 'starting'}),
  });
  try {
    await new Promise(resolve => setTimeout(resolve, 10));
    assert.equal(gate.phase.value, 'starting');
    ready = true;
    await waitFor(() => gate.phase.value === 'ready');
  } finally {
    dispose();
  }
});

test('重试从失败态重来一轮：先让宿主重新拉起，再接着探', async () => {
  let restarts = 0;
  const {gate, dispose} = makeGate({
    probeReady: async () => restarts > 0,
    readReport: async () => ({phase: 'failed', reason: 'timeout'}),
    restartHost: async () => {
      restarts += 1;
      return true;
    },
  });
  try {
    await waitFor(() => gate.phase.value === 'failed');
    assert.equal(gate.failure.value, 'timeout');
    await gate.retry();
    assert.equal(restarts, 1, '重试必须交给宿主重新拉起一轮');
    await waitFor(() => gate.phase.value === 'ready');
  } finally {
    dispose();
  }
});

test('失败态留了降级出口：仍然进入即放行', async () => {
  const {gate, dispose} = makeGate({
    readReport: async () => ({phase: 'failed', reason: 'artifactMissing'}),
  });
  try {
    await waitFor(() => gate.phase.value === 'failed');
    gate.enterAnyway();
    assert.equal(gate.phase.value, 'ready');
    assert.equal(gate.failure.value, null, '放行后不应该再挂着失败原因');
  } finally {
    dispose();
  }
});
