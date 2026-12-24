import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import {describe, test} from 'node:test';
import {resolveTerminalTheme, TERMINAL_MIN_CONTRAST_RATIO} from '../../plugins/lingxi-terminal/src/xtermTheme';
import {resolveTerminalOptions} from '../../plugins/lingxi-terminal/src/xtermOptions';
import {createTerminalMenuActions, resolveTerminalMenuCommands} from '../../plugins/lingxi-terminal/src/terminalContextMenu';
import {
  AUTO_CD_WORKSPACE_KEY,
  readAutoCdWorkspace,
  resolveSpawnCwd,
  writeAutoCdWorkspace,
} from '../../plugins/lingxi-terminal/src/settings';
import {buildPluginTerminalApi} from '../src/plugins/pluginTerminal';
import {validateShortcutText} from '../src/utils/shortcuts';

/**
 * 终端插件与宿主 WebSocket 终端桥的契约守卫。
 */
const REPO_ROOT = path.resolve(import.meta.dirname, '..', '..');
const PLUGIN_DIR = path.join(REPO_ROOT, 'plugins', 'lingxi-terminal');

class FakeWebSocket {
  static readonly OPEN = 1;
  readyState = FakeWebSocket.OPEN;
  binaryType = 'arraybuffer';
  readonly sent: Array<string | Uint8Array> = [];
  closedWith: {code?: number; reason?: string} | null = null;
  private readonly listeners = new Map<string, Set<(event: unknown) => void>>();

  addEventListener(type: string, listener: (event: unknown) => void): void {
    let bucket = this.listeners.get(type);
    if (!bucket) {
      bucket = new Set();
      this.listeners.set(type, bucket);
    }
    bucket.add(listener);
  }

  removeEventListener(type: string, listener: (event: unknown) => void): void {
    this.listeners.get(type)?.delete(listener);
  }

  send(data: string | Uint8Array): void {
    this.sent.push(data);
    if (typeof data === 'string') {
      const parsed = JSON.parse(data) as {type?: string};
      if (parsed.type === 'open') {
        queueMicrotask(() => {
          this.dispatch('message', {
            data: JSON.stringify({
              type: 'opened',
              v: 1,
              sessionId: 'term_1',
              shell: 'cmd',
              shellLabel: '命令提示符',
              shellPath: 'C:\\Windows\\System32\\cmd.exe',
              pid: 9527,
              cols: 100,
              rows: 30,
              flowWindow: 16384,
            }),
          });
        });
      }
    }
  }

  close(code?: number, reason?: string): void {
    this.readyState = 3;
    this.closedWith = {code, reason};
    this.dispatch('close', {code: code ?? 1000});
  }

  dispatch(type: string, event: unknown): void {
    for (const listener of [...(this.listeners.get(type) ?? [])]) {
      listener(event);
    }
  }
}

describe('清单与产物（无客户端原生依赖）', () => {
  test('清单声明 terminal 权限，彻底移除 runtime.node 与 node-pty', () => {
    const manifest = JSON.parse(fs.readFileSync(path.join(PLUGIN_DIR, 'manifest.json'), 'utf8')) as {
      id: string;
      builtin?: boolean;
      frontend?: {module?: string};
      permissions?: string[];
      runtime?: unknown;
      dependencies?: Record<string, string>;
    };
    assert.equal(manifest.id, 'lingxi-terminal');
    assert.equal(manifest.builtin, true);
    assert.equal(manifest.frontend?.module, 'package');
    assert.ok((manifest.permissions ?? []).includes('terminal'), '必须声明 terminal 权限');
    assert.ok(!(manifest.permissions ?? []).includes('native'), '不应再声明 native 权限');
    assert.equal(manifest.runtime, undefined, '不应再声明 runtime.node');
    assert.equal(manifest.dependencies, undefined, '不应再声明 node-pty 依赖');
    assert.equal(fs.existsSync(path.join(PLUGIN_DIR, 'runtime')), false, 'runtime/ 目录必须已删除');
    assert.equal(fs.existsSync(path.join(PLUGIN_DIR, 'deps')), false, 'deps/ 目录必须已删除');
  });

  test('产物里带着新标签页入口卡片', () => {
    const bundle = fs.readFileSync(path.join(PLUGIN_DIR, 'dist', 'index.js'), 'utf8');
    assert.match(bundle, /preview\.newTab\.cards/);
    assert.match(bundle, /new-tab-open-terminal/);
  });

  test('多开：每页终端一个独立 id，已有终端在跑时还能再开一页', async () => {
    const {createTerminal, openTerminal, releaseTerminal} = await import('../../plugins/lingxi-terminal/src/terminals');
    const opened: Array<Record<string, unknown>> = [];
    const ctx = {
      storage: {get: (_key: string, fallback: string) => fallback, set: () => undefined},
      previewTabs: {
        open: (spec: Record<string, unknown>) => {
          opened.push(spec);
          return `plugin:lingxi-terminal:${String(spec.id)}`;
        },
      },
    } as unknown as Parameters<typeof createTerminal>[0];
    const lastOpenedId = (): unknown => opened[opened.length - 1]?.id;

    const first = createTerminal(ctx);
    const second = createTerminal(ctx);
    assert.notEqual(first, second);
    assert.equal(opened.length, 2);

    createTerminal(ctx, {replaceKey: 'new:new-1'});
    assert.equal(opened.at(-1)?.replaceKey, 'new:new-1');
    assert.equal(opened.at(-1)?.title, '终端');

    const third = `plugin:lingxi-terminal:${String(lastOpenedId())}`;
    const before = opened.length;
    assert.equal(openTerminal(ctx), third);
    assert.equal(opened.length, before + 1);

    releaseTerminal(String(lastOpenedId()));
    const afterRelease = opened.length;
    assert.equal(openTerminal(ctx), 'plugin:lingxi-terminal:t2');
    assert.equal(opened.length, afterRelease + 1);
    assert.equal(lastOpenedId(), 't2');
  });

  test('「打开/切换终端」默认快捷键在宿主规则下合法', () => {
    const source = fs.readFileSync(path.join(PLUGIN_DIR, 'src', 'index.ts'), 'utf8');
    const declaration = /registerShortcut\(\{([\s\S]*?)\}\)/.exec(source)?.[1] ?? '';
    assert.match(declaration, /id:\s*'open'/);
    const keys = /keys:\s*'([^']+)'/.exec(declaration)?.[1] ?? '';
    assert.equal(keys, 'Mod+`');
    assert.equal(validateShortcutText(keys, 'global'), null);
  });

  test('产物里注册了终端设置页与自动导航工作区开关', () => {
    const bundle = fs.readFileSync(path.join(PLUGIN_DIR, 'dist', 'index.js'), 'utf8');
    assert.match(bundle, /registerSettingsTab\(/);
    assert.match(bundle, /terminal-auto-cd-workspace-switch/);
  });
});

describe('设置：自动导航到工作区', () => {
  test('默认开启，关闭后不传工作区目录', () => {
    const backing = new Map<string, unknown>();
    const storage = {
      get<T>(key: string, fallback: T): T {
        return backing.has(key) ? (backing.get(key) as T) : fallback;
      },
      set(key: string, value: unknown): void {
        backing.set(key, value);
      },
    };

    assert.equal(readAutoCdWorkspace(storage), true);
    assert.equal(resolveSpawnCwd('D:\\Code\\demo ', readAutoCdWorkspace(storage)), 'D:\\Code\\demo');
    assert.equal(resolveSpawnCwd('   ', readAutoCdWorkspace(storage)), undefined);
    assert.equal(resolveSpawnCwd(null, readAutoCdWorkspace(storage)), undefined);

    writeAutoCdWorkspace(storage, false);
    assert.equal(backing.get(AUTO_CD_WORKSPACE_KEY), false);
    assert.equal(readAutoCdWorkspace(storage), false);
    assert.equal(resolveSpawnCwd('D:\\Code\\demo', readAutoCdWorkspace(storage)), undefined);
  });
});

describe('配色：ANSI 调色板必须跟主题走', () => {
  const lightTokens: Record<string, string> = {
    '--lx-preview-surface': '#ffffff',
    '--lx-text-primary': '#0a0a0a',
    '--lx-text-secondary': '#3f3f46',
    '--lx-text-muted': '#71717a',
    '--lx-text-faint': '#a1a1aa',
    '--lx-accent': '#0a0a0a',
    '--lx-canvas': '#ffffff',
    '--lx-accent-soft': 'rgba(0, 0, 0, 0.05)',
    '--lx-danger': '#e7000b',
    '--lx-success': '#16a34a',
    '--lx-warning': '#d97706',
    '--lx-info': '#525252',
  };
  const read = (name: string): string => lightTokens[name] ?? '';
  const theme = resolveTerminalTheme({getPropertyValue: read}) as Record<string, unknown>;

  test('16 个槽位完整映射且亮白等于正文墨色', () => {
    const slots = [
      'black', 'red', 'green', 'yellow', 'blue', 'magenta', 'cyan', 'white',
      'brightBlack', 'brightRed', 'brightGreen', 'brightYellow', 'brightBlue', 'brightMagenta', 'brightCyan', 'brightWhite',
    ];
    for (const slot of slots) {
      assert.equal(typeof theme[slot], 'string', `${slot} 没有映射到主题令牌`);
    }
    assert.equal(theme.background, '#ffffff');
    assert.equal(theme.brightWhite, '#0a0a0a');
    assert.equal(theme.white, '#3f3f46');
    assert.equal(resolveTerminalOptions({getPropertyValue: read}).minimumContrastRatio, TERMINAL_MIN_CONTRAST_RATIO);
    assert.ok(TERMINAL_MIN_CONTRAST_RATIO >= 4.5);
  });
});

describe('终端右键菜单：复制、粘贴、剪切', () => {
  test('按选区与会话运行状态过滤可用命令', () => {
    assert.deepEqual(resolveTerminalMenuCommands({hasSelection: true, canWrite: true}), [
      'cut', 'copy', 'paste', 'selectAll',
    ]);
    assert.deepEqual(resolveTerminalMenuCommands({hasSelection: false, canWrite: true}), [
      'paste', 'selectAll',
    ]);
    assert.deepEqual(resolveTerminalMenuCommands({hasSelection: true, canWrite: false}), [
      'copy', 'selectAll',
    ]);
    assert.deepEqual(resolveTerminalMenuCommands({hasSelection: false, canWrite: false}), [
      'selectAll',
    ]);
  });

  test('复制保留选区；剪切清空选区；粘贴交回宿主', async () => {
    const written: string[] = [];
    const calls: string[] = [];
    const actions = createTerminalMenuActions({
      selectedText: 'npm run build',
      term: {
        clearSelection: () => calls.push('clearSelection'),
        selectAll: () => calls.push('selectAll'),
        focus: () => calls.push('focus'),
      },
      writeClipboard: async text => {
        written.push(text);
        return true;
      },
    });
    assert.equal(actions.paste, undefined);
    await actions.copy?.();
    assert.deepEqual(written, ['npm run build']);
    assert.deepEqual(calls, ['focus']);
    await actions.cut?.();
    assert.deepEqual(written, ['npm run build', 'npm run build']);
    assert.deepEqual(calls, ['focus', 'clearSelection', 'focus']);
    await actions.selectAll?.();
    assert.deepEqual(calls, ['focus', 'clearSelection', 'focus', 'selectAll', 'focus']);
  });
});

describe('宿主 WebSocket 终端桥（pluginTerminal）', () => {
  test('完成 open/opened 握手，Binary 透传，合批回传 ack，dispose 自动关闭', async () => {
    const prevWebSocket = (globalThis as unknown as {WebSocket?: unknown}).WebSocket;
    (globalThis as unknown as {WebSocket?: unknown}).WebSocket = FakeWebSocket;
    const socket = new FakeWebSocket();
    try {
      const api = buildPluginTerminalApi(undefined, {
        fetchShells: async () => [{kind: 'cmd', label: '命令提示符', path: 'C:\\Windows\\System32\\cmd.exe', available: true}],
        openSocket: async () => socket as unknown as WebSocket,
      });

      const shells = await api.listShells();
      assert.equal(shells[0]?.kind, 'cmd');

      const conn = await api.connect({shell: 'cmd', cols: 100, rows: 30, cwd: 'D:\\demo'});
      assert.equal(conn.sessionId, 'term_1');
      assert.equal(conn.pid, 9527);

      const openFrame = JSON.parse(String(socket.sent[0])) as Record<string, unknown>;
      assert.equal(openFrame.type, 'open');
      assert.equal(openFrame.v, 1);
      assert.equal(openFrame.cwd, 'D:\\demo');

      const received: Uint8Array[] = [];
      conn.onData(chunk => received.push(chunk));
      const payload = new Uint8Array([0x4f, 0x4b]).buffer;
      socket.dispatch('message', {data: payload});
      assert.equal(received.length, 1);
      assert.deepEqual([...received[0]], [0x4f, 0x4b]);

      conn.write('dir\r');
      const written = socket.sent[1];
      assert.ok(written instanceof Uint8Array);
      assert.equal(new TextDecoder().decode(written), 'dir\r');

      conn.ack(4096);
      const ackFrame = JSON.parse(String(socket.sent[2])) as Record<string, unknown>;
      assert.equal(ackFrame.type, 'ack');
      assert.equal(ackFrame.bytes, 4096);

      socket.dispatch('message', {data: JSON.stringify({type: 'ping', ts: 123})});
      const pongFrame = JSON.parse(String(socket.sent[3])) as Record<string, unknown>;
      assert.equal(pongFrame.type, 'pong');
      assert.equal(pongFrame.ts, 123);

      api.dispose();
      assert.equal(socket.closedWith?.code, 1000);
    } finally {
      (globalThis as unknown as {WebSocket?: unknown}).WebSocket = prevWebSocket;
    }
  });
});
