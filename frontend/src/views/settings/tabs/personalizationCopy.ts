import {computed} from 'vue';
import {useI18n} from '../../../i18n';

const messages = {
  'zh-CN': {
    page: '个性设置', title: '灵犀对你的称呼', name: '灵犀的名字', empty: '暂无内容，点击编辑添加',
    tabIdentity: '身份与风格', tabShortcuts: '快捷键', tabMemory: '记忆', tabProfile: '用户资料',
    style: '回复风格', styleHint: '选择预设模板或直接写一段风格要求，作为系统提示词的一部分生效。', stylePreset: '风格预设', styleCustom: '自定义',
    stylePlaceholder: '例如：用东北话回答，先给结论再解释…', instruction: '自定义指令',
    instructionHint: '设置你偏好的工作规范与回答方式。', placeholder: '例如：回答先给结论再展开…',
    edit: '编辑', cancel: '取消', save: '保存更改', saving: '正在保存…', saved: '已保存',
    loading: '正在加载个性化设置…', retry: '重新加载', loadError: '无法读取个性化设置',
    contractError: '个性化配置或回复风格数据不完整，请检查后端接口',
    shortcuts: '快捷键', shortcutsHint: '点击右侧按键后按下组合键即可录制（Esc 取消）。除发送键外都必须带 Ctrl 或 Alt。',
    shortcutRecording: '请按下组合键…', shortcutReset: '恢复默认', shortcutConflict: '快捷键冲突',
    shortcutResetAll: '全部恢复默认',
    shortcutProblems: {
      empty: '组合键不能为空', unparsable: '无法识别的组合键', 'needs-modifier': '请带上 Ctrl/⌘ 或 Alt，否则会抢走正常输入',
    } as Record<string, string>,
    shortcutLabels: {
      toggleSidebar: '收起/展开会话侧边栏', togglePreview: '显示/隐藏右侧预览框',
      toggleSettings: '打开/关闭设置页', newSession: '新建会话',
      sendMessage: '发送消息', insertNewline: '输入框换行',
      interruptAndSend: '打断当前执行并发送',
    } as Record<string, string>,
    shortcutScopes: { global: '全局', input: '输入框' } as Record<string, string>,
    shortcutBuiltinGroup: '内置动作',
    shortcutSystem: '应用失焦也生效',
    shortcutSystemOccupied: '以下系统级快捷键被其它应用占用，仅在应用失焦时不生效',
    memory: '记忆容量',
    memoryHint: '项目 wiki 的两项容量上限，只影响读取与提醒，不改变已有内容；填完回车或失焦即保存。',
    memoryEntries: '目录最多列出',
    memoryEntriesHint: '系统提示词里的项目 wiki 目录最多列出这么多篇；只有篇数超过该值时才提示合并（1~200）。',
    memoryTokens: '单篇 token 上限',
    memoryTokensHint: '单篇写入超过该 token 数时，写入回执里提醒精简或拆分；只提醒，不阻断写入（200~100000）。',
    memoryEntriesError: '篇数必须是 1~200 的整数',
    memoryTokensError: 'token 上限必须是 200~100000 的整数',
    memorySaveFailed: '保存失败，请重试',
    styles: { DEFAULT: '默认', PROFESSIONAL_STRICT: '专业严谨', FRIENDLY: '亲和友善', DIRECT: '直言不讳',
      IMAGINATIVE: '天马行空', EFFECTIVE: '高效务实', TOXIC_TALK: '毒舌吐槽', INSPIRATIONAL_GUIDANCE: '启发引导' } as Record<string, string>,
  },
  'en-US': {
    page: 'Personalization', title: 'What LingXi calls you', name: 'LingXi’s name', empty: 'Not set. Click to add',
    tabIdentity: 'Identity & style', tabShortcuts: 'Shortcuts', tabMemory: 'Memory', tabProfile: 'Profile',
    style: 'Response style', styleHint: 'Pick a preset or write your own tone. It becomes part of the system prompt.', stylePreset: 'Style preset', styleCustom: 'Custom',
    stylePlaceholder: 'For example: answer in plain language, lead with the conclusion…', instruction: 'Custom instructions',
    instructionHint: 'Set your preferred working rules and response style.', placeholder: 'For example: start with the conclusion…',
    edit: 'Edit', cancel: 'Cancel', save: 'Save changes', saving: 'Saving…', saved: 'Saved',
    loading: 'Loading personalization…', retry: 'Reload', loadError: 'Unable to load personalization',
    contractError: 'Personalization or response style data is incomplete. Check the backend API.',
    shortcuts: 'Keyboard shortcuts', shortcutsHint: 'Click a key field and press the combination (Esc cancels). Everything except the send key needs Ctrl or Alt.',
    shortcutRecording: 'Press a combination…', shortcutReset: 'Reset', shortcutConflict: 'Shortcut conflict',
    shortcutResetAll: 'Reset all',
    shortcutProblems: {
      empty: 'A combination is required', unparsable: 'Unrecognized combination', 'needs-modifier': 'Add Ctrl/⌘ or Alt, otherwise normal typing is hijacked',
    } as Record<string, string>,
    shortcutLabels: {
      toggleSidebar: 'Toggle session sidebar', togglePreview: 'Toggle preview panel',
      toggleSettings: 'Toggle settings', newSession: 'New chat',
      sendMessage: 'Send message', insertNewline: 'Insert line break',
      interruptAndSend: 'Interrupt the running turn and send',
    } as Record<string, string>,
    shortcutScopes: { global: 'Global', input: 'Input' } as Record<string, string>,
    shortcutBuiltinGroup: 'Built-in actions',
    shortcutSystem: 'Works when unfocused',
    shortcutSystemOccupied: 'These system-wide shortcuts are taken by other apps and only fail while unfocused',
    memory: 'Memory capacity',
    memoryHint: 'Two capacity limits for the project wiki. They only affect reading and reminders, never existing content. Saved on blur or Enter.',
    memoryEntries: 'Directory lists at most',
    memoryEntriesHint: 'The project wiki directory in the system prompt lists at most this many entries; a merge reminder appears only when the count exceeds it (1–200).',
    memoryTokens: 'Tokens per entry',
    memoryTokensHint: 'When a single write exceeds this token count, the write receipt suggests trimming or splitting it. It only reminds; the write still succeeds (200–100000).',
    memoryEntriesError: 'Entry limit must be an integer from 1 to 200',
    memoryTokensError: 'Token limit must be an integer from 200 to 100000',
    memorySaveFailed: 'Save failed, please retry',
    styles: { DEFAULT: 'Default', PROFESSIONAL_STRICT: 'Professional', FRIENDLY: 'Friendly', DIRECT: 'Direct',
      IMAGINATIVE: 'Imaginative', EFFECTIVE: 'Practical', TOXIC_TALK: 'Witty', INSPIRATIONAL_GUIDANCE: 'Guiding' } as Record<string, string>,
  },
};

export function usePersonalizationCopy() {
  const { locale } = useI18n();
  return computed(() => messages[locale.value]);
}
