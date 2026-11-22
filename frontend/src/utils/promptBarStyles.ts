/**
 * PromptBar（输入区）共享样式常量。
 *
 * <p>这些串原先内联在 `ChatInputArea.vue` 里；插槽化试点把它们抽成独立模块，
 * 让「留在原组件里的按钮」与「搬进默认实现组件的部件」引用**同一份**常量，
 * 避免两处各改一半导致风格漂移。**取值逐字等于搬迁前的原串**（含 `data-[on]:` 变体、
 * 任意值方括号语法与 `var(--lx-text-primary)` 派生色），修改必须同步视觉门禁。</p>
 */

export const MUTED = 'text-lx-primary/55';

export const TOOL_BTN =
  'inline-flex h-7 flex-none cursor-pointer touch-manipulation items-center gap-1 rounded-lg border-0 bg-transparent px-2 text-lx-fs-md font-medium outline-none select-none text-lx-primary/70 [font:inherit] [-webkit-tap-highlight-color:transparent] [transition:background-color_150ms_ease,color_150ms_ease] data-[on]:bg-lx-primary/8 data-[on]:text-lx-primary [@media(hover:hover)_and_(pointer:fine)]:hover:bg-lx-primary/8 [@media(hover:hover)_and_(pointer:fine)]:hover:text-lx-primary data-[max]:text-lx-accent-spark!';
export const ICON_BTN =
  'inline-grid h-7 w-7 flex-none cursor-pointer touch-manipulation place-items-center rounded-lg border-0 bg-transparent p-0 outline-none select-none text-lx-primary/60 [font:inherit] [-webkit-tap-highlight-color:transparent] [transition:background-color_150ms_ease,color_150ms_ease,transform_160ms_cubic-bezier(0.23,1,0.32,1)] active:[transform:scale(0.94)] data-[on]:bg-lx-primary/8 data-[on]:text-lx-primary motion-reduce:active:[transform:none] [@media(hover:hover)_and_(pointer:fine)]:hover:bg-lx-primary/8 [@media(hover:hover)_and_(pointer:fine)]:hover:text-lx-primary';
