/**
 * 将聊天 SSE 流中的思考增量与工具调用状态（150ms 节流）同步到内置浏览器虚拟鼠标 HUD。
 *
 * <p>这里只推阶段标签与流式文案，不传 x/y 坐标，保留 Rust `browser_mcp` 驱动的精确指针位置。</p>
 *
 * <p>HUD 只对展开着的网页标签有意义，推送与否由 {@link BrowserAgentHudBridge.setTargetAvailable} 统一开关。</p>
 */
import type {AgentEvent} from '../../types/Event';
import type {ProjectPageAgentHudRequest} from '../../types/projectPagePreview';

const THROTTLE_MS = 150;
const HIDE_DELAY_MS = 700;
const MAX_BUFFER_CHARS = 160;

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
  browser_network_detail: '查看请求详情',
  browser_evaluate: '执行页面脚本',
  browser_press_key: '按键操作',
  browser_type: '输入文本',
  browser_batch: '批量操作页面',
};

function formatToolLabel(rawName: string | undefined): string {
  const name = String(rawName || '').trim();
  if (!name) return '调用工具';
  const shortName = name.includes('__') ? name.split('__').pop() || name : name;
  if (BROWSER_TOOL_LABELS[shortName]) {
    return BROWSER_TOOL_LABELS[shortName];
  }
  return `调用 · ${shortName.slice(0, 24)}`;
}

function appendRollingTail(current: string, delta: string): string {
  const next = current + delta;
  return next.length > MAX_BUFFER_CHARS ? next.slice(next.length - MAX_BUFFER_CHARS) : next;
}

export interface BrowserAgentHudBridge {
  onEvent: (event: AgentEvent) => void;
  /**
   * 声明当前是否存在可承载 HUD 的网页标签（预览面板展开且有页面标签）。
   *
   * <p>目标不存在时主进程没有标签可落，每次 invoke 只会换回 {@code applied:false}，整条链路必须静默。
   * 置位与清除都由调用方按预览状态驱动；清除瞬间补发一次隐藏，避免再展开时看到过期的气泡文案。</p>
   */
  setTargetAvailable: (available: boolean) => void;
  dispose: () => void;
}

export function createBrowserAgentHudBridge(): BrowserAgentHudBridge {
  let thinkingBuf = '';
  let lastSentAt = 0;
  let throttleTimer: number | null = null;
  let hideTimer: number | null = null;
  let pendingPatch: ProjectPageAgentHudRequest | null = null;
  let targetAvailable = false;

  const getUpdater = () =>
    typeof window === 'undefined' ? undefined : window.electronAPI?.projectPage?.updateAgentHud;

  const canPush = () => targetAvailable && getUpdater() !== undefined;

  const clearHideTimer = () => {
    if (hideTimer !== null) {
      window.clearTimeout(hideTimer);
      hideTimer = null;
    }
  };

  const clearThrottleTimer = () => {
    if (throttleTimer !== null) {
      window.clearTimeout(throttleTimer);
      throttleTimer = null;
    }
  };

  const sendNow = (patch: ProjectPageAgentHudRequest) => {
    const updateAgentHud = getUpdater();
    if (!targetAvailable || !updateAgentHud) return;
    lastSentAt = Date.now();
    void updateAgentHud(patch).catch(() => undefined);
  };

  /** 目标消失时补一次隐藏：关上气泡并清掉主进程手上的流式文案。 */
  const hideNow = () => {
    const updateAgentHud = getUpdater();
    if (!updateAgentHud) return;
    lastSentAt = Date.now();
    void updateAgentHud({active: false, streamText: ''}).catch(() => undefined);
  };

  const setTargetAvailable = (available: boolean) => {
    const next = available === true;
    if (next === targetAvailable) return;
    targetAvailable = next;
    if (next) return;
    clearThrottleTimer();
    clearHideTimer();
    pendingPatch = null;
    thinkingBuf = '';
    hideNow();
  };

  const pushThrottled = (patch: ProjectPageAgentHudRequest) => {
    if (!canPush()) return;
    clearHideTimer();
    const now = Date.now();
    const elapsed = now - lastSentAt;
    if (elapsed >= THROTTLE_MS && throttleTimer === null) {
      pendingPatch = null;
      sendNow(patch);
      return;
    }
    pendingPatch = patch;
    if (throttleTimer === null) {
      throttleTimer = window.setTimeout(() => {
        throttleTimer = null;
        if (pendingPatch) {
          const toSend = pendingPatch;
          pendingPatch = null;
          sendNow(toSend);
        }
      }, Math.max(0, THROTTLE_MS - elapsed));
    }
  };

  const pushImmediate = (patch: ProjectPageAgentHudRequest) => {
    if (!canPush()) return;
    clearHideTimer();
    clearThrottleTimer();
    pendingPatch = null;
    sendNow(patch);
  };

  const scheduleHide = () => {
    if (!canPush()) return;
    clearThrottleTimer();
    pendingPatch = null;
    clearHideTimer();
    hideTimer = window.setTimeout(() => {
      hideTimer = null;
      thinkingBuf = '';
      sendNow({active: false, streamText: ''});
    }, HIDE_DELAY_MS);
  };

  const onEvent = (event: AgentEvent) => {
    if (!canPush()) return;
    switch (event.type) {
      case 'EXECUTION_STARTED':
      case 'EXECUTION_RESUME':
        thinkingBuf = '';
        pushImmediate({active: true, phase: 'thinking', label: '思考中', streamText: ''});
        break;

      case 'PARTIAL_THINKING': {
        const chunk = typeof event.content === 'string' ? event.content : '';
        if (!chunk) return;
        thinkingBuf = appendRollingTail(thinkingBuf, chunk);
        pushThrottled({active: true, phase: 'thinking', label: '思考中', streamText: thinkingBuf});
        break;
      }

      case 'TOOL_CALL_PREPARE':
      case 'TOOL_CALL': {
        const label = formatToolLabel(event.toolName);
        pushImmediate({active: true, phase: 'busy', label, streamText: ''});
        break;
      }

      case 'TOOL_COMPLETED':
        thinkingBuf = '';
        pushThrottled({active: true, phase: 'thinking', label: '分析结果', streamText: ''});
        break;

      case 'EXECUTION_SUSPENDED':
        pushImmediate({active: true, phase: 'paused', label: '等待确认', streamText: ''});
        break;

      case 'EXECUTION_COMPLETED':
      case 'EXECUTION_FAILED':
      case 'EXECUTION_CANCELLED':
        scheduleHide();
        break;

      default:
        break;
    }
  };

  const dispose = () => {
    clearThrottleTimer();
    clearHideTimer();
    pendingPatch = null;
    thinkingBuf = '';
  };

  return {onEvent, setTargetAvailable, dispose};
}
