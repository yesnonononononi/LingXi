/**
 * 运动指令的**载荷契约**守卫。
 *
 * <p>为什么单独守它：`bridge.ts` 是运动事实的生产者，`window.ts` 的 `asMotionFact`
 * 是消费者，两端校验的是同一组字段名（`phase` / `gait` / `facing`）。生产者曾发
 * `moving` / `mode` / `vx` / `vy`，消费者把每一条都判成非法**整条丢弃** ——
 * 类型系统看不见（载荷是 `{type: string, [key: string]: unknown}`），单测也看不见，
 * 只有在真机上表现为"跟随漫游时不切步态、控制台被 `phase 非法` 刷屏"。
 * 所以这里从生产者侧钉住字段名与值域，改坏任何一项都会红。</p>
 */
import test from 'node:test';
import assert from 'node:assert/strict';
import { createPluginPetBridge, type PetCommand } from '../src/bridge';
import type { PluginWindowContext } from '../../frontend/src/plugins/types';

const PHASES = ['moving', 'arrived', 'aborted'];
const GAITS = ['none', 'walk', 'run'];

function buildBridge(bounds: { x: number; y: number; width: number; height: number }) {
  const store = new Map<string, unknown>();
  const commands: PetCommand[] = [];

  const ctx = {
    pluginId: 'desktop-pet',
    windowId: 'float',
    rootElement: {} as HTMLElement,
    window: {
      id: 'float',
      pluginId: 'desktop-pet',
      show: async () => true,
      hide: async () => true,
      toggle: async () => true,
      isVisible: async () => true,
      setClickThrough: async () => true,
      setPosition: async () => true,
      getBounds: async () => bounds,
      beginDrag: async () => bounds,
      endDrag: async () => bounds,
      animateTo: async () => true,
      onCursor: () => () => {},
      onCommand: () => () => {},
      onVisibilityChange: () => () => {},
      openContextMenu: () => {},
      prefersReducedMotion: async () => false,
    },
    storage: {
      get: <T>(key: string, fallback: T): T => (store.has(key) ? (store.get(key) as T) : fallback),
      set: (key: string, value: unknown) => void store.set(key, value),
      remove: (key: string) => void store.delete(key),
    },
    system: { prefersReducedMotion: async () => false },
    styles: { add: () => () => {} },
  } as unknown as PluginWindowContext;

  const bridge = createPluginPetBridge(ctx);
  bridge.onCommand((command) => commands.push(command));
  return { bridge, commands };
}

const motionCommands = (commands: PetCommand[]): PetCommand[] =>
  commands.filter((command) => command.type === 'motion');

test('运动指令载荷使用 phase/gait/facing（消费者 asMotionFact 的字段名）', async () => {
  const { bridge, commands } = buildBridge({ x: 0, y: 0, width: 360, height: 540 });
  // roam 默认开：漫游目标随机，落点必然与目标不同，会产出 moving 事实
  await bridge.motionIntent?.({ mode: 'roam', reason: 'test' });
  await new Promise((resolve) => setTimeout(resolve, 160));
  await bridge.motionIntent?.({ mode: 'idle', reason: 'test' });

  const motions = motionCommands(commands);
  assert.ok(motions.length > 0, '漫游期间必须产生运动事实');
  for (const command of motions) {
    assert.ok(PHASES.includes(String(command.phase)), `phase 必须是 ${PHASES.join('/')}，实际 ${String(command.phase)}`);
    assert.ok(GAITS.includes(String(command.gait)), `gait 必须是 ${GAITS.join('/')}，实际 ${String(command.gait)}`);
    assert.ok(command.facing === -1 || command.facing === 1, `facing 必须是 -1 或 1，实际 ${String(command.facing)}`);
    const pos = command.pos as { x: number; y: number } | undefined;
    assert.ok(typeof pos?.x === 'number' && typeof pos?.y === 'number', 'pos 必须带数值坐标');
    assert.equal(command.moving, undefined, '不得再发旧载荷字段 moving');
    assert.equal(command.mode, undefined, '不得再发旧载荷字段 mode');
  }
});
