import type {Component} from 'vue';
import type {ImageProcessItem} from '../utils/readImageTools';
import type {RendererContext} from '../components/chat/process/processRenderers';

export type Disposable = () => void;

export interface SlashCommandContext {
  readonly getText: () => string;
  readonly setText: (text: string) => void;
  readonly appendText: (text: string) => void;
  readonly focusInput: () => void;
}

export interface SlashCommandContribution {
  readonly id: string;
  readonly name: string;
  readonly desc: string;
  readonly run: (ctx: SlashCommandContext) => void | Promise<void>;
}

export interface ProcessRendererContribution {
  readonly id: string;
  /** 优先级越高越先匹配；默认 100，高于内置 PROCESS_RENDERERS 兜底链。 */
  readonly priority?: number;
  readonly match: (item: ImageProcessItem, ctx: RendererContext) => boolean;
  readonly component: Component;
}

export interface PluginContext {
  readonly pluginId: string;
  registerCommand: (cmd: SlashCommandContribution) => Disposable;
  registerProcessRenderer: (spec: ProcessRendererContribution) => Disposable;
  onDispose: (fn: Disposable) => void;
}

export interface LingXiPlugin {
  readonly id: string;
  readonly name: string;
  readonly version: string;
  readonly description?: string;
  activate: (ctx: PluginContext) => void | Promise<void>;
}

export interface RegisteredPluginInfo {
  readonly id: string;
  readonly name: string;
  readonly version: string;
  readonly description?: string;
  readonly active: boolean;
  readonly error?: string;
  readonly commandCount: number;
  readonly rendererCount: number;
}
