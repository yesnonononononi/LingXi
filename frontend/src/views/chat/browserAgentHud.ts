/**
 * 内置浏览器 Agent 虚拟鼠标 HUD 与操控态生命周期桥接。
 *
 * <p>状态机严格门控：仅在 Agent 本轮首次调用内置 {@code lingxi-browser} MCP 浏览器操作工具时进入操控态，
 * 未触及浏览器工具的普通对话与外置 MCP 调用保持 {@code idle} 零 IPC 空转。</p>
 *
 * <p>只同步简洁动作阶段（调用工具名 / 思考中 / 等待确认），不推送流式思考正文，也不传 x/y 坐标，
 * 指针坐标由 Rust {@code browser_mcp} 精确驱动；进入操控态后持续保持光晕与虚拟鼠标（中途调用非浏览器工具不关闭），
 * 直到本轮会话执行结束时统一释放操控态与指针。</p>
 */
import type {AgentEvent} from '../../types/Event';

type BrowserHudState = 'idle' | 'browser_busy' | 'browser_thinking' | 'browser_paused';

const BUILTIN_BROWSER_SERVER_NAMES = new Set(['lingxi-browser', 'lingxi_browser']);

const BROWSER_TOOL_LABELS: Record<string, string> = {
  browser_navigate: '打开页面',
  browser_click: '点击元素',
  browser_fill: '填入内容',
  browser_query: '读取页面结构',
  browser_screenshot: '查看页面截图',
  browser_tabs: '切换标签页',
  browser_wait: '等待页面就绪',
  browser_scroll: '滚动页面',
  browser_console: '检查控制台日志',
  browser_network: '检查网络请求',
  browser_evaluate: '执行页面脚本',
  browser_press_key: '按键操作',
  browser_batch: '批量操作页面',
  browser_wait_user: '等待页面操作',
};

const BUILTIN_BROWSER_SINGLE_UNDERSCORE_PREFIXES = [
  'mcp_lingxi-browser_',
  'mcp_lingxi_browser_',
  'lingxi-browser_',
  'lingxi_browser_',
];

function extractBuiltInBrowserToolShortName(rawName: string | undefined): string | null {
  const name = String(rawName || '').trim();
  if (!name) return null;
  if (name.includes('__')) {
    const parts = name.split('__').filter(Boolean);
    if (parts.length < 2) return null;
    const shortName = parts[parts.length - 1];
    const serverName = parts[parts.length - 2].toLowerCase();
    if (!BUILTIN_BROWSER_SERVER_NAMES.has(serverName)) return null;
    return BROWSER_TOOL_LABELS[shortName] ? shortName : null;
  }
  const lower = name.toLowerCase();
  for (const prefix of BUILTIN_BROWSER_SINGLE_UNDERSCORE_PREFIXES) {
    if (lower.startsWith(prefix)) {
      const shortName = name.slice(prefix.length);
      return BROWSER_TOOL_LABELS[shortName] ? shortName : null;
    }
  }
  return BROWSER_TOOL_LABELS[name] ? name : null;
}

export function isBuiltInBrowserTool(rawName: string | undefined): boolean {
  return extractBuiltInBrowserToolShortName(rawName) !== null;
}

function formatBrowserToolLabel(rawName: string | undefined): string {
  const shortName = extractBuiltInBrowserToolShortName(rawName);
  return shortName ? BROWSER_TOOL_LABELS[shortName] : '操作页面';
}

export interface BrowserAgentHudOptions {
  /** 单轮执行首次调用内置 lingxi-browser 工具时触发（用于按设置自动展开右侧预览面板，同轮内不重复弹开）。 */
  onFirstBrowserTool?: () => void;
  /** 进入或退出浏览器操控态时同步给调用方，供响应式判断 require_choice 是否镜像到浏览器悬浮层。 */
  onActiveChange?: (active: boolean) => void;
}

export interface BrowserAgentHudBridge {
  onEvent: (event: AgentEvent) => void;
  /** 当前会话是否已进入内置浏览器操控生命周期（用于判定是否将 require_choice 镜像到浏览器悬浮卡）。 */
  isActive: () => boolean;
  /**
   * 声明当前是否存在可承载 HUD 的网页标签（预览面板展开且有页面标签）。
   *
   * <p>目标不可用时整条链路静默；目标就绪且当前已处于操控态时立刻补发激活，目标消失时释放。</p>
   */
  setTargetAvailable: (available: boolean) => void;
  /** 显式结束本轮操控态（用于会话运行态转非运行态兜底，避免断流漏掉终态事件导致光晕残留）。 */
  release: () => void;
  dispose: () => void;
}

export function createBrowserAgentHudBridge(options?: BrowserAgentHudOptions): BrowserAgentHudBridge {
  let state: BrowserHudState = 'idle';
  let lastPhase = '';
  let lastLabel = '';
  let targetAvailable = false;
  let autoOpenedInRun = false;

  const getUpdater = () =>
    typeof window === 'undefined' ? undefined : window.desktopAPI?.projectPage?.updateAgentHud;

  const canPush = () => targetAvailable && getUpdater() !== undefined;

  const pushActive = (nextState: Exclude<BrowserHudState, 'idle'>, phase: string, label: string) => {
    const wasIdle = state === 'idle';
    const unchanged = state === nextState && lastPhase === phase && lastLabel === label;
    state = nextState;
    lastPhase = phase;
    lastLabel = label;
    if (wasIdle) options?.onActiveChange?.(true);
    if (unchanged || !canPush()) return;
    const updateAgentHud = getUpdater();
    if (!updateAgentHud) return;
    void updateAgentHud({active: true, phase, label}).catch(() => undefined);
  };

  /** 结束操控生命周期：关闭指针、解除光晕/锁栏并停止后续派发。 */
  const releaseControl = () => {
    if (state === 'idle') return;
    state = 'idle';
    lastPhase = '';
    lastLabel = '';
    options?.onActiveChange?.(false);
    const updateAgentHud = getUpdater();
    if (!updateAgentHud) return;
    void updateAgentHud({active: false, releaseControl: true}).catch(() => undefined);
  };

  const setTargetAvailable = (available: boolean) => {
    const next = available === true;
    if (next === targetAvailable) return;
    targetAvailable = next;
    if (next) {
      if (state !== 'idle') {
        const updateAgentHud = getUpdater();
        if (updateAgentHud) {
          void updateAgentHud({active: true, phase: lastPhase, label: lastLabel}).catch(() => undefined);
        }
      }
    } else {
      releaseControl();
    }
  };

  const onEvent = (event: AgentEvent) => {
    switch (event.type) {
      case 'TOOL_CALL_PREPARE':
      case 'TOOL_CALL': {
        if (isBuiltInBrowserTool(event.toolName)) {
          if (!autoOpenedInRun) {
            autoOpenedInRun = true;
            options?.onFirstBrowserTool?.();
          }
          pushActive('browser_busy', 'busy', formatBrowserToolLabel(event.toolName));
        } else if (state === 'browser_busy') {
          // 会话执行尚未结束：切去调用非浏览器工具时保持光晕与虚拟鼠标，仅切回思考态。
          pushActive('browser_thinking', 'thinking', '思考中');
        }
        break;
      }

      case 'TOOL_COMPLETED':
        if (state === 'browser_busy') {
          pushActive('browser_thinking', 'thinking', '思考中');
        }
        break;

      case 'EXECUTION_SUSPENDED':
        if (state !== 'idle') {
          pushActive('browser_paused', 'paused', '等待确认');
        }
        break;

      case 'EXECUTION_RESUME':
        if (state === 'browser_paused') {
          pushActive('browser_thinking', 'thinking', '思考中');
        }
        break;

      case 'EXECUTION_STARTED':
      case 'EXECUTION_COMPLETED':
      case 'EXECUTION_FAILED':
      case 'EXECUTION_CANCELLED':
        autoOpenedInRun = false;
        releaseControl();
        break;

      default:
        break;
    }
  };

  const release = () => {
    autoOpenedInRun = false;
    releaseControl();
  };

  const dispose = () => {
    release();
  };

  return {onEvent, isActive: () => state !== 'idle', setTargetAvailable, release, dispose};
}
