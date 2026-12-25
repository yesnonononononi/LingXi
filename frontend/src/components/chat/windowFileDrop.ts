/**
 * 窗口级文件拖放的目标仲裁。
 *
 * <p>窗口只有一个，输入区可以有多个（主视图 + 各分屏）：桌面端的拖放事件是窗口级的，若每个输入区
 * 各自监听，一次拖入会把同一批文件塞进所有输入框，并让它们互相抢焦点。这里只挂一个监听，
 * 按下面的规则挑出唯一的目标输入区。</p>
 *
 * <p>规则：最近获得过焦点的输入区优先；还没有任何输入区获得过焦点时，落到最早挂载的那个（主视图）。</p>
 */

interface DropTarget {
  readonly token: symbol;
  readonly accept: (paths: readonly string[]) => void;
}

const targets: DropTarget[] = [];
let focusedToken: symbol | null = null;
let disposeDesktopListener: (() => void) | null = null;

/** 当前拖放落点：焦点所在的那个，否则最早挂载的那个。 */
const resolveTarget = (): DropTarget | null => {
  const focused = focusedToken ? targets.find(target => target.token === focusedToken) : undefined;
  return focused ?? targets[0] ?? null;
};

export interface WindowFileDropHandle {
  /** 标记本输入区为最近聚焦者：之后的窗口拖放优先落到它上面。 */
  markFocused: () => void;
  dispose: () => void;
}

/** 登记一个窗口拖放接收者；桌面拖放事件只交给当前唯一的目标。 */
export function registerWindowFileDropTarget(accept: (paths: readonly string[]) => void): WindowFileDropHandle {
  const token = Symbol('chat-input-drop-target');
  targets.push({token, accept});
  if (!disposeDesktopListener) {
    disposeDesktopListener = window.desktopAPI?.onFileDrop?.((event) => {
      if (event.paths.length === 0) return;
      resolveTarget()?.accept(event.paths);
    }) ?? null;
  }
  return {
    markFocused: () => { focusedToken = token; },
    dispose: () => {
      const index = targets.findIndex(target => target.token === token);
      if (index >= 0) targets.splice(index, 1);
      if (focusedToken === token) focusedToken = null;
      if (targets.length === 0 && disposeDesktopListener) {
        disposeDesktopListener();
        disposeDesktopListener = null;
      }
    },
  };
}
