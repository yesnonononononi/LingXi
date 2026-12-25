import {computed, onBeforeUnmount, onMounted, reactive, ref} from 'vue';
import type {PersonalizationDraft, PersonalizationVO, ReplyStyleOption} from '../../../services/personalization';
import {PersonalizationAPI} from '../../../services/personalization';
import {extractErrorMessage} from '../../../utils/error';
import {setGreetingUserName} from '../../../composables/useGreeting';
import {applyShortcutBindings, systemShortcutFailures} from '../../../composables/useShortcuts';
import {findShortcutConflicts, normalizeShortcutMap, type ShortcutConflict, type ShortcutDescriptor} from '../../../utils/shortcuts';
import {findShortcutDescriptor, listShortcuts} from '../../../shortcuts/actionRegistry';
import {usePersonalizationCopy} from './personalizationCopy';
import {toast} from '../../../composables/useToast';

/** 设置页的快捷键分组：内置一组，每个插件一组。 */
export interface ShortcutGroup {
  readonly owner: string;
  readonly label: string;
  readonly items: readonly ShortcutDescriptor[];
}

export function usePersonalizationTab() {
  const copy = usePersonalizationCopy();
  const config = ref<PersonalizationVO | null>(null);
  const styles = ref<ReplyStyleOption[]>([]);
  const draft = reactive<PersonalizationDraft>({
    title: '', commonAgentName: '', replyStyle: '', customInstruction: '', shortcuts: normalizeShortcutMap(null),
  });
  const loading = ref(true);
  const saving = ref(false);
  const error = ref('');
  let generation = 0;

  /**
   * 快捷键冲突：同一组合绑到两个动作时必须拦住保存。
   *
   * <p>不能只靠「后者覆盖前者」的运行时行为兜底 —— 用户会以为两个动作都能用，
   * 结果其中一个永远不触发。比较范围是**整张动作注册表**（内置 + 已启用插件），
   * 插件键撞上宿主的 Mod+B 一样会被拦下。</p>
   *
   * <p>已停用插件留下的绑定也算占位：它们在保存时会被原样提交，撞上内置键后端同样会拒 ——
   * 在这里先报出来，用户至少知道是哪条残留占着这个组合。</p>
   */
  const shortcutDescriptors = computed<ShortcutDescriptor[]>(() => {
    const declared = listShortcuts();
    const stale = Object.keys(draft.shortcuts)
      .filter(actionId => !declared.some(descriptor => descriptor.id === actionId))
      .map(actionId => ({
        id: actionId,
        label: actionId,
        owner: 'stale',
        scope: 'global' as const,
        defaultKeys: '',
      }));
    return [...declared, ...stale];
  });
  const shortcutConflicts = computed<ShortcutConflict[]>(() => findShortcutConflicts(draft.shortcuts, shortcutDescriptors.value));
  const shortcutsBlocked = computed(() => shortcutConflicts.value.length > 0);

  /** 按归属分组：内置动作在前，插件按启用顺序追加。 */
  const shortcutGroups = computed<ShortcutGroup[]>(() => {
    const groups: { owner: string; label: string; items: ShortcutDescriptor[] }[] = [];
    for (const descriptor of listShortcuts()) {
      const existing = groups.find(group => group.owner === descriptor.owner);
      if (existing) {
        existing.items.push(descriptor);
        continue;
      }
      const label = descriptor.owner === 'host'
        ? copy.value.shortcutBuiltinGroup
        : (descriptor.ownerLabel ?? descriptor.owner);
      groups.push({ owner: descriptor.owner, label, items: [descriptor] });
    }
    return groups;
  });

  /** 展示名：内置动作走 i18n 文案，插件动作用插件自己声明的那份。 */
  const shortcutLabel = (actionId: string): string =>
    copy.value.shortcutLabels[actionId] ?? findShortcutDescriptor(actionId)?.label ?? actionId;

  /** 该动作的默认组合（恢复默认按描述符走，不再查内置默认表）。 */
  const shortcutDefaultKeys = (actionId: string): string => findShortcutDescriptor(actionId)?.defaultKeys ?? '';

  const dirty = computed(() => {
    const saved = config.value;
    if (!saved) return false;
    if (draft.title !== (saved.title ?? '')) return true;
    if (draft.commonAgentName !== (saved.commonAgentName ?? '')) return true;
    if (draft.replyStyle !== saved.replyStyle) return true;
    if (draft.customInstruction !== (saved.customInstruction ?? '')) return true;
    return JSON.stringify(draft.shortcuts) !== JSON.stringify(normalizeShortcutMap(saved.shortcuts, listShortcuts()));
  });

  async function load() {
    const request = ++generation;
    loading.value = true;
    error.value = '';
    try {
      const [current, options] = await Promise.all([PersonalizationAPI.current(), PersonalizationAPI.replyStyles()]);
      if (request !== generation) return;
      if (current.code !== 1) throw new Error(current.errMsg || copy.value.loadError);
      if (options.code !== 1) throw new Error(options.errMsg || copy.value.loadError);
      if (current.data?.id == null) throw new Error(copy.value.contractError);
      config.value = current.data;
      styles.value = options.data ?? [];
      Object.assign(draft, {
        title: current.data.title ?? '', commonAgentName: current.data.commonAgentName ?? '',
        replyStyle: current.data.replyStyle, customInstruction: current.data.customInstruction ?? '',
        shortcuts: normalizeShortcutMap(current.data.shortcuts, listShortcuts()),
      });
    } catch (cause) {
      if (request === generation) error.value = extractErrorMessage(cause);
    } finally {
      if (request === generation) loading.value = false;
    }
  }

  async function save(options?: { silent?: boolean }): Promise<boolean> {
    if (!config.value || !dirty.value || saving.value || loading.value) return false;
    if (shortcutsBlocked.value) {
      toast(`${copy.value.shortcutConflict}：${shortcutConflicts.value.map(item => item.text).join(' / ')}`, 'danger');
      return false;
    }
    const request = generation;
    const snapshot: PersonalizationDraft = {
      title: draft.title,
      commonAgentName: draft.commonAgentName,
      replyStyle: draft.replyStyle,
      customInstruction: draft.customInstruction,
      shortcuts: { ...draft.shortcuts },
    };
    saving.value = true;
    try {
      const result = await PersonalizationAPI.update({ id: config.value.id, ...snapshot });
      if (request !== generation) return false;
      if (result.code !== 1) throw new Error(result.errMsg || copy.value.loadError);
      // 称呼与快捷键都即时生效：模块级缓存的欢迎语、窗口级监听的绑定都不等下一次刷新。
      setGreetingUserName(snapshot.title);
      applyShortcutBindings(snapshot.shortcuts);
      config.value = {
        ...config.value,
        title: snapshot.title,
        commonAgentName: snapshot.commonAgentName,
        replyStyle: snapshot.replyStyle,
        customInstruction: snapshot.customInstruction,
        shortcuts: { ...snapshot.shortcuts },
      };
      if (!options?.silent) {
        toast(copy.value.saved, 'success');
      }
      return true;
    } catch (cause) {
      if (request === generation) toast(extractErrorMessage(cause), 'danger');
      return false;
    } finally {
      saving.value = false;
    }
  }

  onMounted(load);
  onBeforeUnmount(() => { generation++; });
  return {
    copy, config, styles, draft, loading, saving, error, dirty,
    shortcutConflicts, shortcutsBlocked, shortcutGroups, shortcutLabel, shortcutDefaultKeys,
    systemShortcutFailures, load, save,
  };
}
