import assert from 'node:assert/strict';
import fs from 'node:fs';
import {createRequire} from 'node:module';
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
import {validateShortcutText} from '../src/utils/shortcuts';

/**
 * 终端插件的契约守卫。
 *
 * <p>两层：①清单必须带 `native` + `runtime.node` + 依赖版本，否则宿主根本不起进程；
 * ②node 侧协议要真能跑 —— 在**普通 Node** 里加载真实的 `runtime/terminal.cjs`，
 * 用假的 `process.parentPort` 冒充宿主。node-pty 是 N-API 且包内自带 prebuilds，
 * Node 与桌面宿主里加载的是同一份二进制，不用为了测它去起桌面壳。</p>
 */

const require_ = createRequire(import.meta.url);
const REPO_ROOT = path.resolve(import.meta.dirname, '..', '..');
const PLUGIN_DIR = path.join(REPO_ROOT, 'plugins', 'lingxi-terminal');
const RUNTIME_ENTRY = path.join(PLUGIN_DIR, 'runtime', 'terminal.cjs');

const shellLaunch = require_(path.join(PLUGIN_DIR, 'runtime', 'shellLaunch.cjs'));

interface Reply {
  readonly id: string;
  readonly ok: boolean;
  readonly result?: unknown;
  readonly error?: string;
}

describe('清单与依赖', () => {
  test('体检通过：runtime.node + native 权限 + 依赖版本对齐', () => {
    const manifest = JSON.parse(fs.readFileSync(path.join(PLUGIN_DIR, 'manifest.json'), 'utf8')) as {
      id: string;
      module?: string;
      permissions?: string[];
      runtime?: {node?: string};
      dependencies?: Record<string, string>;
    };
    assert.equal(manifest.id, 'lingxi-terminal');
    assert.equal(manifest.module, 'package', '自带 node 侧依赖必须是包形态');
    assert.equal(manifest.runtime?.node, 'runtime/terminal.cjs');
    assert.ok(fs.existsSync(RUNTIME_ENTRY), 'runtime/terminal.cjs 入口必须存在');
    assert.ok((manifest.permissions ?? []).includes('native'), '原生模块必须声明 native');

    const declaredVersion = manifest.dependencies?.['node-pty'];
    assert.equal(declaredVersion, '1.1.0');
    const depPkg = JSON.parse(
      fs.readFileSync(path.join(PLUGIN_DIR, 'deps', 'node_modules', 'node-pty', 'package.json'), 'utf8'),
    ) as {version: string};
    assert.equal(depPkg.version, declaredVersion, 'node-pty 声明版本与实际安装版本必须一致');
  });

  test('产物里带着新标签页入口卡片（和设计原型并排的那张）', () => {
    const bundle = fs.readFileSync(path.join(PLUGIN_DIR, 'dist', 'index.js'), 'utf8');
    // 卡片是插件贡献的：漏掉这条 contribute，用户在新标签页里就找不到终端入口，
    // 而插件本身还是「装好了」的状态 —— 这种半残最容易漏测。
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

    // 固定 id 的老实现会被宿主就地覆盖：第二页永远生不出来，用户看到的是「跳回原来那页」
    const first = createTerminal(ctx);
    const second = createTerminal(ctx);
    assert.notEqual(first, second, '第二页终端必须换标签键，否则宿主只会把第一页就地更新');
    assert.equal(opened.length, 2);

    // 卡片顶掉空白页：replaceKey 透传给宿主，用户看到的是原地变身而不是并排多开
    createTerminal(ctx, {replaceKey: 'new:new-1'});
    assert.equal(opened.at(-1)?.replaceKey, 'new:new-1');
    assert.equal(opened.at(-1)?.title, '终端', '多开不该把标题改成终端 1 / 终端 2');

    // 命令与快捷键是幂等打开/切换：只重新激活最近一页，不叠新 pty
    const third = `plugin:lingxi-terminal:${String(lastOpenedId())}`;
    const before = opened.length;
    assert.equal(openTerminal(ctx), third);
    assert.equal(opened.length, before + 1, 'openTerminal 只重新激活，不新增标签');

    // 最近一页关掉后，切回还活着的那页，而不是凭空再开一页
    releaseTerminal(String(lastOpenedId()));
    const afterRelease = opened.length;
    assert.equal(openTerminal(ctx), `plugin:lingxi-terminal:t2`, '台账里已注销的标签不能再被切换回去');
    assert.equal(opened.length, afterRelease + 1);
    assert.equal(lastOpenedId(), 't2');
  });

  test('「打开/切换终端」是可改键动作，默认键在宿主规则下必须合法', () => {
    const source = fs.readFileSync(path.join(PLUGIN_DIR, 'src', 'index.ts'), 'utf8');
    const declaration = /registerShortcut\(\{([\s\S]*?)\}\)/.exec(source)?.[1] ?? '';
    assert.match(declaration, /id:\s*'open'/);
    const keys = /keys:\s*'([^']+)'/.exec(declaration)?.[1] ?? '';
    assert.equal(keys, 'Mod+`');
    // 宿主 declareShortcut 会按同一套规则校验插件默认键：这里不合法 = 插件一启用就加载失败，
    // 而失败现场只有一个「插件激活失败」，用户根本猜不到是键位写错
    assert.equal(validateShortcutText(keys, 'global'), null);

    const bundle = fs.readFileSync(path.join(PLUGIN_DIR, 'dist', 'index.js'), 'utf8');
    assert.match(bundle, /registerShortcut\(\{\s*id: "open"/);
  });

  test('产物里注册了终端设置页与自动导航工作区开关', () => {
    const bundle = fs.readFileSync(path.join(PLUGIN_DIR, 'dist', 'index.js'), 'utf8');
    assert.match(bundle, /registerSettingsTab\(/);
    assert.match(bundle, /terminal-auto-cd-workspace-switch/);
  });
});

describe('设置：自动导航到工作区', () => {
  test('默认开启，关闭后不向 pty.spawn 传工作区目录', () => {
    const backing = new Map<string, unknown>();
    const storage = {
      get<T>(key: string, fallback: T): T {
        return backing.has(key) ? (backing.get(key) as T) : fallback;
      },
      set(key: string, value: unknown): void {
        backing.set(key, value);
      },
    };

    assert.equal(readAutoCdWorkspace(storage), true, '缺省应自动进入工作区');
    assert.equal(resolveSpawnCwd('D:\\Code\\demo ', readAutoCdWorkspace(storage)), 'D:\\Code\\demo');
    assert.equal(resolveSpawnCwd('   ', readAutoCdWorkspace(storage)), undefined);
    assert.equal(resolveSpawnCwd(null, readAutoCdWorkspace(storage)), undefined);

    writeAutoCdWorkspace(storage, false);
    assert.equal(backing.get(AUTO_CD_WORKSPACE_KEY), false);
    assert.equal(readAutoCdWorkspace(storage), false);
    assert.equal(resolveSpawnCwd('D:\\Code\\demo', readAutoCdWorkspace(storage)), undefined);
  });
});

/**
 * 中文乱码的守卫。
 *
 * <p>乱码不在 xterm 侧（pty 管道固定 UTF-8、node-pty 也按 UTF-8 解码），而在子进程按什么
 * 编码写字节：代码页 936 + locale C 时，Git for Windows 的 `ls` 会把中文文件名吐成
 * `'VLAN□□'$'\236'...`。这里锁住「两个来源都堵上」这件事，别再退回默认。</p>
 */
describe('编码：中文不许乱码', () => {
  test('环境补 UTF-8 locale，用户自己配的不动', () => {
    const filled = shellLaunch.buildSpawnEnv({PATH: 'C:\\Windows'});
    assert.equal(filled.LANG, 'C.UTF-8');
    assert.equal(filled.PATH, 'C:\\Windows', '原有环境变量必须原样带过去');

    const byUser = shellLaunch.buildSpawnEnv({LANG: 'zh_CN.GBK'});
    assert.equal(byUser.LANG, 'zh_CN.GBK', '用户指定了 locale 就不能被覆盖');

    const byLcAll = shellLaunch.buildSpawnEnv({LC_ALL: 'zh_CN.GBK'});
    assert.equal(byLcAll.LANG, undefined, 'LC_ALL 优先级更高，别再补 LANG 去和它打架');
  });

  test('每个 shell 都把会话切到 UTF-8', () => {
    assert.deepEqual(shellLaunch.shellArgs('cmd'), ['/K', 'chcp 65001>nul']);
    for (const kind of ['pwsh', 'powershell']) {
      const args = shellLaunch.shellArgs(kind) as string[];
      assert.ok(args.includes('-NoExit'), `${kind} 必须是交互会话，否则命令跑完就退`);
      const script = args.join(' ');
      assert.match(script, /\[Console\]::OutputEncoding=\[System\.Text\.Encoding\]::UTF8/);
      assert.match(script, /chcp 65001/, '只设 OutputEncoding 改不了控制台代码页');
    }
    assert.deepEqual(shellLaunch.shellArgs('bash'), []);
  });
});

/**
 * 配色守卫：终端的 ANSI 16 色必须落在宿主令牌上。
 *
 * <p>线上事故形态：亮色主题下 PowerShell 把输入行写成 `ESC[97m`（亮白），xterm 缺省调色板
 * 里亮白≈纯白，而预览面板底也是纯白 —— 用户打进去的字直接看不见。这里把「16 个槽位都有
 * 映射、亮白等于正文墨色」钉死，退回缺省调色板必红。</p>
 */
describe('配色：ANSI 调色板必须跟主题走', () => {
  /** 亮色主题的一撮令牌（真实值取自 theme/tokens.css）。 */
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

  test('16 个槽位一个都不能留给 xterm 缺省值', () => {
    const slots = [
      'black', 'red', 'green', 'yellow', 'blue', 'magenta', 'cyan', 'white',
      'brightBlack', 'brightRed', 'brightGreen', 'brightYellow', 'brightBlue', 'brightMagenta', 'brightCyan', 'brightWhite',
    ];
    for (const slot of slots) {
      assert.equal(typeof theme[slot], 'string', `${slot} 没有映射到主题令牌`);
    }
  });

  test('亮白 = 正文墨色：白底上的输入文字不能消失', () => {
    assert.equal(theme.background, '#ffffff');
    assert.equal(theme.brightWhite, '#0a0a0a', 'PowerShell 输入行走 ESC[97m');
    assert.equal(theme.white, '#3f3f46', 'ESC[37m 也要读得清');
  });

  test('对比度兜底接在 xterm 配置上', () => {
    assert.equal(resolveTerminalOptions({getPropertyValue: read}).minimumContrastRatio, TERMINAL_MIN_CONTRAST_RATIO);
    assert.ok(TERMINAL_MIN_CONTRAST_RATIO >= 4.5, '低于 AA 正文阈值就白设了');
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

  test('复制写剪贴板保留选区；剪切写剪贴板并清空选区；粘贴交给宿主原生通路', async () => {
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

    assert.equal(actions.paste, undefined, '粘贴应回落宿主原生粘贴命令');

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

/**
 * 用假的 parentPort 装一次插件 node 侧。
 *
 * <p>runtime 在模块顶层注册 `parentPort.on('message')`，所以每装一次都要清 require 缓存，
 * 否则第二个用例拿到的是新假对象、而插件还挂在旧假对象上，请求会石沉大海。</p>
 */
function loadRuntime() {
  const replies: Reply[] = [];
  const events: Array<{event: string; payload: Record<string, unknown>}> = [];
  let onMessage: ((event: {data: unknown}) => void) | undefined;

  const fakeParentPort = {
    on(_name: string, handler: (event: {data: unknown}) => void) {
      onMessage = handler;
    },
    postMessage(message: unknown) {
      const typed = message as {
        t: string;
        id?: string;
        ok?: boolean;
        result?: unknown;
        error?: string;
        event?: string;
        payload?: Record<string, unknown>;
      };
      if (typed.t === 'res') replies.push(typed as Reply);
      else if (typed.t === 'evt') events.push({event: String(typed.event), payload: typed.payload ?? {}});
    },
  };
  (process as unknown as {parentPort: unknown}).parentPort = fakeParentPort;
  delete require_.cache[RUNTIME_ENTRY];
  require_(RUNTIME_ENTRY);
  assert.ok(onMessage, '插件必须在加载时注册 message 监听');

  let seq = 0;
  const call = (method: string, params: Record<string, unknown> = {}): Reply => {
    const id = `t${++seq}`;
    onMessage?.({data: {t: 'req', id, method, params}});
    const reply = replies.find(item => item.id === id);
    assert.ok(reply, `${method} 没有同步应答`);
    return reply;
  };
  const waitFor = async (predicate: () => boolean, label: string): Promise<void> => {
    const deadline = Date.now() + 10000;
    while (Date.now() < deadline) {
      if (predicate()) return;
      await new Promise(resolve => setTimeout(resolve, 50));
    }
    assert.fail(`等待超时：${label}`);
  };
  /** 收掉本次装的会话，别把 conpty 进程留给后面的用例。 */
  const dispose = () => {
    for (const sessionId of ['p1', 'p2', 'p3', 'p4']) call('pty.kill', {sessionId});
  };
  return {call, events, waitFor, dispose};
}

describe('node 侧协议', {skip: process.platform !== 'win32'}, () => {
  test('shells.list：只给绝对路径与可用性，不做 PATH 猜测', () => {
    const {call, dispose} = loadRuntime();
    const reply = call('shells.list');
    assert.equal(reply.ok, true);
    const shells = reply.result as Array<{kind: string; label: string; path: string; available: boolean}>;
    assert.deepEqual(
      shells.map(item => item.kind),
      ['pwsh', 'powershell', 'cmd'],
    );
    for (const shell of shells) {
      assert.equal(path.isAbsolute(shell.path), true, `${shell.kind} 必须是绝对路径`);
      assert.equal(typeof shell.available, 'boolean');
    }
    assert.equal(
      shells.find(item => item.kind === 'cmd')?.available,
      true,
      'cmd 在任何 Windows 上都在',
    );
    dispose();
  });

  test('未知方法与未知会话：明确报错，不静默', () => {
    const {call, dispose} = loadRuntime();
    const unknown = call('pty.nope');
    assert.equal(unknown.ok, false);
    assert.match(String(unknown.error), /未知方法/);

    const missing = call('pty.write', {sessionId: 'p404', data: 'x'});
    assert.equal(missing.ok, false);
    assert.match(String(missing.error), /终端会话已结束/);
    dispose();
  });

  test('真起一条 cmd：输出、尺寸与退出都按协议回来', async () => {
    const {call, events, waitFor} = loadRuntime();
    const spawned = call('pty.spawn', {shell: 'cmd', cols: 100, rows: 30});
    assert.equal(spawned.ok, true, String(spawned.error));
    const session = spawned.result as {sessionId: string; shell: string; pid: number};
    assert.match(session.sessionId, /^p\d+$/);
    assert.equal(session.shell, 'cmd');
    assert.equal(typeof session.pid, 'number');

    call('pty.write', {sessionId: session.sessionId, data: 'echo LX-TERMINAL-OK\r\n'});
    await waitFor(
      () =>
        events.some(
          item =>
            item.event === 'pty.data' &&
            item.payload.sessionId === session.sessionId &&
            String(item.payload.data).includes('LX-TERMINAL-OK'),
        ),
      '收到命令输出',
    );

    call('pty.resize', {sessionId: session.sessionId, cols: 80, rows: 24});
    call('pty.write', {sessionId: session.sessionId, data: 'exit\r\n'});
    await waitFor(
      () => events.some(item => item.event === 'pty.exit' && item.payload.sessionId === session.sessionId),
      '收到退出事件',
    );

    const ended = call('pty.write', {sessionId: session.sessionId, data: 'x'});
    assert.equal(ended.ok, false, '会话结束后再写必须报错');
  });

  test('两条会话并存：各自独立的 sessionId 与输出，关掉一条不影响另一条', async () => {
    const {call, events, waitFor} = loadRuntime();
    const spawn = (): string => {
      const reply = call('pty.spawn', {shell: 'cmd', cols: 100, rows: 30});
      assert.equal(reply.ok, true, String(reply.error));
      return (reply.result as {sessionId: string}).sessionId;
    };
    const first = spawn();
    const second = spawn();
    assert.notEqual(first, second, '多开的前提是每次 spawn 拿到独立会话，否则两条标签抢一个 shell');

    try {
      const outputOf = (sessionId: string): string =>
        events
          .filter(item => item.event === 'pty.data' && item.payload.sessionId === sessionId)
          .map(item => String(item.payload.data))
          .join('');
      call('pty.write', {sessionId: first, data: 'echo LX-FIRST\r\n'});
      call('pty.write', {sessionId: second, data: 'echo LX-SECOND\r\n'});
      await waitFor(() => outputOf(first).includes('LX-FIRST') && outputOf(second).includes('LX-SECOND'), '两条会话各自回显');
      assert.doesNotMatch(outputOf(first), /LX-SECOND/, '同一标签只该看到自己那条 shell 的输出');

      // 关掉一页：另一页必须照常可写，用户不会因为关了一个终端而丢另一个
      call('pty.kill', {sessionId: first});
      const stillAlive = call('pty.write', {sessionId: second, data: 'echo LX-ALIVE\r\n'});
      assert.equal(stillAlive.ok, true, String(stillAlive.error));
      await waitFor(() => outputOf(second).includes('LX-ALIVE'), '另一条会话仍然可写');
    } finally {
      for (const sessionId of [first, second]) call('pty.kill', {sessionId});
    }
  });

  test('真起一条 cmd：代码页、locale 与中文输出都是 UTF-8', async () => {
    const {call, events, waitFor} = loadRuntime();
    const spawned = call('pty.spawn', {shell: 'cmd', cols: 120, rows: 30});
    assert.equal(spawned.ok, true, String(spawned.error));
    const session = spawned.result as {sessionId: string};
    const outputOf = (): string =>
      events
        .filter(item => item.event === 'pty.data' && item.payload.sessionId === session.sessionId)
        .map(item => String(item.payload.data))
        .join('');
    const write = (data: string): void => {
      call('pty.write', {sessionId: session.sessionId, data});
    };

    try {
      write('chcp\r\n');
      await waitFor(() => /65001/.test(outputOf()), '代码页切到 65001');

      write('echo %LANG%\r\n');
      await waitFor(() => outputOf().includes(shellLaunch.UTF8_LOCALE), '子进程拿到 UTF-8 locale');

      // 命令本身只含 ASCII、中文只出现在输出里：这条才证明「输出编码」，而不是命令行回显
      write('node -e "console.log(String.fromCharCode(20013,25991))"\r\n');
      await waitFor(() => outputOf().includes('中文'), '中文输出没有被转码');

      assert.doesNotMatch(outputOf(), /□|\uFFFD/, '中文被解成占位符，说明管道两侧编码不一致');

      write('exit\r\n');
      await waitFor(
        () => events.some(item => item.event === 'pty.exit' && item.payload.sessionId === session.sessionId),
        '收到退出事件',
      );
    } finally {
      // 断言失败时 shell 还活着，不收掉这个 conpty 测试进程就退不出去
      call('pty.kill', {sessionId: session.sessionId});
    }
  });

  test('pty.spawn 传入合法 cwd 时落在目标目录；非法目录安全回落不报错', async () => {
    const {call, events, waitFor} = loadRuntime();
    const targetDir = path.join(PLUGIN_DIR, 'runtime');
    const validSpawn = call('pty.spawn', {shell: 'cmd', cols: 120, rows: 30, cwd: targetDir});
    assert.equal(validSpawn.ok, true, String(validSpawn.error));
    const validId = (validSpawn.result as {sessionId: string}).sessionId;

    const missingDir = path.join(PLUGIN_DIR, '__non_existent_workspace_dir__');
    const fallbackSpawn = call('pty.spawn', {shell: 'cmd', cols: 120, rows: 30, cwd: missingDir});
    assert.equal(fallbackSpawn.ok, true, `非法 cwd 应回落默认目录而非报错：${String(fallbackSpawn.error)}`);
    const fallbackId = (fallbackSpawn.result as {sessionId: string}).sessionId;

    const outputOf = (sessionId: string): string =>
      events
        .filter(item => item.event === 'pty.data' && item.payload.sessionId === sessionId)
        .map(item => String(item.payload.data))
        .join('');

    try {
      call('pty.write', {sessionId: validId, data: 'cd\r\n'});
      await waitFor(
        () => outputOf(validId).toLowerCase().includes(targetDir.toLowerCase()),
        'cmd 落在指定工作区目录',
      );
      call('pty.write', {sessionId: fallbackId, data: 'echo LX-FALLBACK-OK\r\n'});
      await waitFor(() => outputOf(fallbackId).includes('LX-FALLBACK-OK'), '非法目录回落后会话可正常交互');
    } finally {
      call('pty.kill', {sessionId: validId});
      call('pty.kill', {sessionId: fallbackId});
    }
  });
});
