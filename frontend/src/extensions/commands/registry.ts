import {shallowReactive} from 'vue';
import type {Disposable} from '../slots/contract';
import {normalizeContributionKey} from '../slots/dispatch';

/**
 * 斜杠命令执行时由输入区提供的动作上下文。
 *
 * <p>契约放在这里而不是输入区组件里：插件注册命令时要立刻拿到真实类型，
 * 否则调用点只能靠 `as` 断言猜方法名（猜错了运行期静默无反应）。</p>
 */
export interface CommandActionContext {
  readonly getText: () => string;
  readonly setText: (text: string) => void;
  readonly appendText: (text: string) => void;
  readonly focusInput: () => void;
}

/** 斜杠命令输入定义（不产出 VNode，归属独立命令通道）。 */
export interface SlashCommandInput<Ctx = CommandActionContext> {
  readonly key: string;
  readonly name: string;
  readonly desc: string;
  /**
   * 菜单图标：若干段 `path d`（1024 视框），宿主按 currentColor 填充。
   *
   * <p>收的是形状数据而不是整段 SVG 标记：命令列表里既排宿主命令也排插件命令，
   * 用 `v-html` 渲染插件给的标记等于把注入面交出去；尺寸与颜色也必须归宿主统一。</p>
   */
  readonly icon?: readonly string[];
  readonly run: (ctx: Ctx) => void | Promise<void>;
}

/** 注册后的标准化命令条目。 */
export interface RegisteredCommand<Ctx = CommandActionContext> {
  readonly key: string;
  readonly pluginId: string;
  readonly name: string;
  readonly desc: string;
  readonly icon?: readonly string[];
  readonly run: (ctx: Ctx) => void | Promise<void>;
}

/**
 * 斜杠命令注册表：同 `key` 或同命令 `name` 冲突时在装载期立即抛错，禁止静默抢占。
 */
export class CommandRegistry {
  private readonly items = shallowReactive<RegisteredCommand[]>([]);

  register<Ctx = CommandActionContext>(cmd: SlashCommandInput<Ctx>, pluginId = 'host'): Disposable {
    const key = normalizeContributionKey(cmd.key, pluginId);
    const trimmedName = cmd.name.trim();
    if (!trimmedName) {
      throw new Error(`命令名称不能为空: key=${key}`);
    }

    const dupKey = this.items.find(existing => existing.key === key);
    if (dupKey) {
      throw new Error(`命令冲突: key=${key}, 已被 ${dupKey.key} 占用`);
    }
    const dupName = this.items.find(existing => existing.name === trimmedName);
    if (dupName) {
      throw new Error(`命令冲突: name=/${trimmedName}, 已被 ${dupName.key} 占用`);
    }

    const entry: RegisteredCommand = {
      key,
      pluginId,
      name: trimmedName,
      desc: cmd.desc,
      icon: cmd.icon,
      run: cmd.run as (ctx: CommandActionContext) => void | Promise<void>,
    };
    this.items.push(entry);

    let disposed = false;
    return () => {
      if (disposed) return;
      disposed = true;
      const idx = this.items.indexOf(entry);
      if (idx >= 0) {
        this.items.splice(idx, 1);
      }
    };
  }

  /** 返回当前全部已注册命令（响应式数组，供命令面板消费）。 */
  list(): readonly RegisteredCommand[] {
    return this.items;
  }

  /** 按命令名精确查找。 */
  findByName(name: string): RegisteredCommand | undefined {
    return this.items.find(item => item.name === name);
  }

  /** 清空全部命令，仅用于测试隔离。 */
  reset(): void {
    this.items.splice(0, this.items.length);
  }
}

/** 默认全局命令注册表实例。 */
export const globalCommandRegistry = new CommandRegistry();
