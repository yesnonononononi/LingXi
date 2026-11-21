import type {
  ChatMessageTab,
  InteractionCardTab,
  OfficialPackCategory,
  OfficialPackEntry,
  TaskProgressTab,
} from './types';

function createLiquidGlassSubTabEntries<T extends string>(
  category: 'taskProgress' | 'interactionCard' | 'chatMessage',
  tabField: 'taskProgressTab' | 'interactionTab' | 'chatMessageTab',
  tabs: readonly { key: T; id: string; label: string }[],
  loaderKey: 'liquidGlassTaskProgressPack' | 'liquidGlassInteractionCardPack' | 'liquidGlassChatMessagePack',
): OfficialPackEntry[] {
  return tabs.map(tab => ({
    meta: {
      id: tab.id,
      category,
      [tabField]: tab.key,
      name: `液态玻璃 · ${tab.label}`,
      description: '冰透磨砂折射玻璃质感，支持与任意主题或组件自由混搭。',
      version: '1.0.0',
      capabilities: ['液态玻璃', '半透明折射'],
      preview: { canvas: '#070b14', surface: '#162038', accent: '#38bdf8', text: '#f0f9ff' },
    },
    load: async () => (await import('./builtin/liquidGlassSuite'))[loaderKey],
  }));
}

/**
 * 内置官方扩展包清单：
 * 按 category 分类注册，不同分类可同时叠加激活，未启用时不会加载包体 chunk。
 */
export const OFFICIAL_PACKS: readonly OfficialPackEntry[] = Object.freeze([
  // ========== 主题皮肤 (theme · 全套 8 项预设，支持逐项自由替换) ==========
  {
    meta: {
      id: 'liquid-glass',
      category: 'theme',
      name: '液态玻璃',
      description: '冰透折射毛玻璃全套主题：一键覆盖字体、极光背景、半透辐射侧栏、玻璃输入舱、过程流与全套卡片。',
      version: '1.0.0',
      capabilities: ['全套 8 项预设', '液态折射', '可自由混搭'],
      preview: { canvas: '#070b14', surface: '#162038', accent: '#38bdf8', text: '#f0f9ff' },
      preset: {
        font: 'modern-sans-font',
        background: 'aurora-glass',
        sidebar: 'floating-sidebar',
        input: 'glass-input',
        motion: 'soft-ink-stream',
        taskProgress: {
          background: 'liquid-glass-tp-bg',
          checklist: 'liquid-glass-tp-checklist',
          pendingQueue: 'liquid-glass-tp-queue',
        },
        interactionCard: {
          approval: 'liquid-glass-ic-approval',
          plan: 'liquid-glass-ic-plan',
          choice: 'liquid-glass-ic-choice',
        },
        chatMessage: {
          userMessage: 'liquid-glass-cm-user',
          messageItem: 'liquid-glass-cm-item',
          processThought: 'liquid-glass-cm-thought',
          processTool: 'liquid-glass-cm-tool',
          processSubAgent: 'liquid-glass-cm-subagent',
        },
      },
    },
    load: async () => (await import('./builtin/liquidGlassSuite')).liquidGlassThemePack,
  },
  {
    meta: {
      id: 'obsidian-editorial',
      category: 'theme',
      name: '曜石编辑风',
      description: '暖金编辑全套主题：书卷衬线体 + 暮光余晖 + 强调导轨边栏 + 悬浮胶囊输入栏 + 琥珀工坊卡片。',
      version: '1.0.0',
      capabilities: ['全套 8 项预设', '明暗配色', '可自由混搭'],
      preview: { canvas: '#0b0a09', surface: '#141210', accent: '#d4a359', text: '#f4f4f5' },
      preset: {
        font: 'editorial-serif-font',
        background: 'sunset-glow',
        sidebar: 'accent-rail-sidebar',
        input: 'capsule-pill-input',
        motion: 'soft-ink-stream',
        taskProgress: {
          background: 'amber-craft-background-task',
          checklist: 'amber-craft-checklist',
          pendingQueue: 'amber-craft-pending-queue',
        },
        interactionCard: {
          approval: 'amber-guard-approval',
          plan: 'sunset-editorial-plan',
          choice: 'rpg-quest-choice',
        },
        chatMessage: {
          userMessage: 'terminal-tui-user-message',
          messageItem: 'terminal-tui-message-stream',
          processThought: 'terminal-tui-thought',
          processTool: 'terminal-tui-tool',
          processSubAgent: 'terminal-tui-sub-agent',
        },
      },
    },
    load: async () => (await import('./builtin/obsidianEditorial')).obsidianEditorialPack,
  },
  {
    meta: {
      id: 'forest-moss',
      category: 'theme',
      name: '森系松苔',
      description: '护眼工程全套主题：现代清雅体 + 点阵网格 + 无界边栏 + 底线输入栏 + 翡翠蓝图卡片。',
      version: '1.0.0',
      capabilities: ['全套 8 项预设', '护眼低饱和', '可自由混搭'],
      preview: { canvas: '#070d0a', surface: '#101c15', accent: '#10b981', text: '#ecfdf5' },
      preset: {
        font: 'modern-sans-font',
        background: 'blueprint-grid',
        sidebar: 'minimal-borderless-sidebar',
        input: 'neon-underline-input',
        motion: 'crisp-instant-stream',
        taskProgress: {
          background: 'amber-craft-background-task',
          checklist: 'amber-craft-checklist',
          pendingQueue: 'amber-craft-pending-queue',
        },
        interactionCard: {
          approval: 'amber-guard-approval',
          plan: 'emerald-blueprint-plan',
          choice: 'rpg-quest-choice',
        },
        chatMessage: {
          userMessage: 'terminal-tui-user-message',
          messageItem: 'terminal-tui-message-stream',
          processThought: 'terminal-tui-thought',
          processTool: 'terminal-tui-tool',
          processSubAgent: 'terminal-tui-sub-agent',
        },
      },
    },
    load: async () => (await import('./builtin/forestMoss')).forestMossPack,
  },
  {
    meta: {
      id: 'crimson-neon',
      category: 'theme',
      name: '绯红赛博',
      description: '赛博指挥台全套主题：极客等宽体 + 极光背景 + 导轨边栏 + 全息输入舱 + 线框 HUD 套件。',
      version: '1.0.0',
      capabilities: ['全套 8 项预设', '高对比度', '可自由混搭'],
      preview: { canvas: '#0c0609', surface: '#1a0d14', accent: '#f43f5e', text: '#fff1f2' },
      preset: {
        font: 'geek-mono-font',
        background: 'aurora-glass',
        sidebar: 'accent-rail-sidebar',
        input: 'orbital-deck-input',
        motion: 'pulse-stream',
        taskProgress: {
          background: 'neon-hud-background-task',
          checklist: 'neon-hud-checklist',
          pendingQueue: 'neon-hud-pending-queue',
        },
        interactionCard: {
          approval: 'cyber-aurora-approval',
          plan: 'emerald-blueprint-plan',
          choice: 'neon-pill-choice',
        },
        chatMessage: {
          userMessage: 'cyber-wireframe-user-message',
          messageItem: 'cyber-wireframe-message-stream',
          processThought: 'cyber-wireframe-thought',
          processTool: 'cyber-wireframe-tool',
          processSubAgent: 'cyber-wireframe-sub-agent',
        },
      },
    },
    load: async () => (await import('./builtin/crimsonNeon')).crimsonNeonPack,
  },

  // ========== 文字字体 (font) ==========
  {
    meta: {
      id: 'editorial-serif-font',
      category: 'font',
      name: '书卷衬线体',
      description: '正文字体切换为衬线阅读栈，代码块搭配清晰等宽字体，适合长文阅读与写作。',
      version: '1.0.0',
      capabilities: ['正文字体', '代码字体'],
      fontPreview: { sample: 'Aa 永字八法 · code()', family: "'Georgia', 'Noto Serif SC', serif" },
    },
    load: async () => (await import('./builtin/editorialSerifFont')).editorialSerifFontPack,
  },
  {
    meta: {
      id: 'geek-mono-font',
      category: 'font',
      name: '极客等宽体',
      description: '全局正文与代码块统一采用等宽技术字体栈，呈现终端与 IDE 一体化质感。',
      version: '1.0.0',
      capabilities: ['全局等宽', '终端风'],
      fontPreview: { sample: 'const lx = 0x2A; // 等宽对齐', family: "'JetBrains Mono', 'Cascadia Mono', monospace" },
    },
    load: async () => (await import('./builtin/geekMonoFont')).geekMonoFontPack,
  },
  {
    meta: {
      id: 'modern-sans-font',
      category: 'font',
      name: '现代清雅体',
      description: '清爽几何无衬线字体栈搭配代码等宽字体，优化高分屏下的中英文混排观感。',
      version: '1.0.0',
      capabilities: ['无衬线', '混排优化'],
      fontPreview: { sample: 'LingXi Agent · 清晰现代排版', family: "'Inter', 'HarmonyOS Sans SC', 'PingFang SC', sans-serif" },
    },
    load: async () => (await import('./builtin/modernSansFont')).modernSansFontPack,
  },

  // ========== 主页背景 (background) ==========
  {
    meta: {
      id: 'aurora-glass',
      category: 'background',
      name: '极光氛围背景',
      description: '替换主页背景表面为极光渐变光斑，营造柔和通透的视觉氛围。',
      version: '1.0.0',
      capabilities: ['背景 Slot', '环境光晕'],
      preview: { canvas: '#04090b', surface: '#0b161c', accent: '#14b8a6', text: '#f4f4f5' },
    },
    load: async () => (await import('./builtin/auroraGlass')).auroraGlassPack,
  },
  {
    meta: {
      id: 'blueprint-grid',
      category: 'background',
      name: '工程点阵网格',
      description: '在主页背景绘制极细坐标点阵网格与边缘渐隐遮罩，兼顾工程感与可读性。',
      version: '1.0.0',
      capabilities: ['背景 Slot', '坐标点阵'],
      preview: { canvas: '#0a0a0c', surface: '#141418', accent: '#64748b', text: '#f8fafc' },
    },
    load: async () => (await import('./builtin/blueprintGrid')).blueprintGridPack,
  },
  {
    meta: {
      id: 'sunset-glow',
      category: 'background',
      name: '暮光余晖',
      description: '暖金与琥珀色对角渐变光晕铺底，让对话工作区呈现柔和暖意。',
      version: '1.0.0',
      capabilities: ['背景 Slot', '暖色光晕'],
      preview: { canvas: '#140c07', surface: '#1e120b', accent: '#f59e0b', text: '#fffbeb' },
    },
    load: async () => (await import('./builtin/sunsetGlow')).sunsetGlowPack,
  },

  // ========== 侧边栏 (sidebar) ==========
  {
    meta: {
      id: 'floating-sidebar',
      category: 'sidebar',
      name: '悬浮玻璃侧边栏',
      description: '将侧边栏改造为圆角悬浮毛玻璃卡片，并升级底部设置入口为胶囊指示样式。',
      version: '1.0.0',
      capabilities: ['侧边栏底栏 Slot', '悬浮毛玻璃'],
    },
    load: async () => (await import('./builtin/floatingSidebar')).floatingSidebarPack,
  },
  {
    meta: {
      id: 'minimal-borderless-sidebar',
      category: 'sidebar',
      name: '极简无界边栏',
      description: '移除侧边栏右侧分割线并叠加柔和毛玻璃，让导航区自然融入底层画布。',
      version: '1.0.0',
      capabilities: ['无边框', '画布融合'],
    },
    load: async () => (await import('./builtin/minimalBorderlessSidebar')).minimalBorderlessSidebarPack,
  },
  {
    meta: {
      id: 'accent-rail-sidebar',
      category: 'sidebar',
      name: '强调色导轨边栏',
      description: '在侧边栏左侧边缘增加强调色细光导轨，提升高频切换会话时的空间锚定感。',
      version: '1.0.0',
      capabilities: ['强调导轨', '层次强化'],
    },
    load: async () => (await import('./builtin/accentRailSidebar')).accentRailSidebarPack,
  },

  // ========== 输入框 (input) ==========
  {
    meta: {
      id: 'glass-input',
      category: 'input',
      name: '流光玻璃输入栏',
      description: '输入卡片改为半透明毛玻璃容器 + 聚焦流光边框，并替换为胶囊上下文用量徽标。',
      version: '1.0.0',
      capabilities: ['上下文 Slot', '毛玻璃输入栏'],
    },
    load: async () => (await import('./builtin/glassInput')).glassInputPack,
  },
  {
    meta: {
      id: 'capsule-pill-input',
      category: 'input',
      name: '悬浮胶囊输入栏',
      description: '采用 28px 超大圆角与三级立体浮起阴影，打造饱满圆润的交互输入舱。',
      version: '1.0.0',
      capabilities: ['大圆角胶囊', '立体阴影'],
    },
    load: async () => (await import('./builtin/capsulePillInput')).capsulePillInputPack,
  },
  {
    meta: {
      id: 'neon-underline-input',
      category: 'input',
      name: '极简底线输入栏',
      description: '隐藏四周边框与阴影，聚焦时仅点亮底部强调色指示线，专注纯文本输入。',
      version: '1.0.0',
      capabilities: ['极简无框', '底线聚焦'],
    },
    load: async () => (await import('./builtin/neonUnderlineInput')).neonUnderlineInputPack,
  },
  {
    meta: {
      id: 'orbital-deck-input',
      category: 'input',
      name: '全息指挥台输入舱',
      description: '全面重构上下文遥测仪、可搜索模型矩阵与等离子发射/中止按钮，搭配微点阵底纹、能量导轨与物理弹簧反馈。',
      version: '1.0.0',
      capabilities: ['三槽位全重构', '全息指挥台', '物理弹簧动效'],
      preview: { canvas: '#060a10', surface: '#0f172a', accent: '#00a6f4', text: '#f1f5f9' },
    },
    load: async () => (await import('./builtin/orbitalDeckInput')).orbitalDeckInputPack,
  },

  // ========== 渲染动效 (motion) ==========
  {
    meta: {
      id: 'pulse-stream',
      category: 'motion',
      name: '流式脉冲套件',
      description: '替换输入区发送按钮为极简胶囊样式，并优化流式文本渐显与思维链呼吸节奏。',
      version: '1.0.0',
      capabilities: ['发送按钮 Slot', '流式动效'],
    },
    load: async () => (await import('./builtin/pulseStream')).pulseStreamPack,
  },
  {
    meta: {
      id: 'crisp-instant-stream',
      category: 'motion',
      name: '极速零延迟套件',
      description: '将流式文本 arrival 与思维链动效压缩至 90ms 内，追求零拖影的极速响应感。',
      version: '1.0.0',
      capabilities: ['极速流式', '低动画延迟'],
    },
    load: async () => (await import('./builtin/crispInstantStream')).crispInstantStreamPack,
  },
  {
    meta: {
      id: 'soft-ink-stream',
      category: 'motion',
      name: '墨韵缓显套件',
      description: '拉长流式渐显与卡片入场缓动曲线，呈现舒缓柔和的水墨晕染阅读节奏。',
      version: '1.0.0',
      capabilities: ['舒缓渐显', '阅读节奏'],
    },
    load: async () => (await import('./builtin/softInkStream')).softInkStreamPack,
  },

  // ========== 任务进度 (taskProgress) ==========
  {
    meta: {
      id: 'neon-hud-background-task',
      category: 'taskProgress',
      taskProgressTab: 'background',
      name: '指挥台遥测 · 内置 Slot',
      description: '内置极限组件重构：波形胶囊、运行中/已结束 KPI 遥测条、状态筛选与可一键复制的终端日志抽屉。',
      version: '1.0.0',
      capabilities: ['内置 Slot 极限', 'KPI 遥测', '日志一键复制'],
      preview: { canvas: '#0f172a', surface: '#1e1b4b', accent: '#22d3ee', text: '#e0f2fe' },
    },
    load: async () => (await import('./builtin/neonHudBackgroundTask')).neonHudBackgroundTaskPack,
  },
  {
    meta: {
      id: 'amber-craft-background-task',
      category: 'taskProgress',
      taskProgressTab: 'background',
      name: '声呐雷达 · 纯 CSS',
      description: '外部纯 CSS 极限：不改组件结构，用扫光胶囊、雷达脉冲边框、等宽指标标签与暗色终端输出井打造战术外观。',
      version: '1.0.0',
      capabilities: ['纯 CSS 极限', '雷达脉冲', '零 JS 依赖'],
      preview: { canvas: '#ecfdf5', surface: '#064e3b', accent: '#10b981', text: '#065f46' },
    },
    load: async () => (await import('./builtin/amberCraftBackgroundTask')).amberCraftBackgroundTaskPack,
  },
  {
    meta: {
      id: 'neon-hud-checklist',
      category: 'taskProgress',
      taskProgressTab: 'checklist',
      name: '轨道里程碑 · 内置 Slot',
      description: '内置极限组件重构：SVG 环形进度胶囊、四态分段占比条、步骤状态过滤与发光垂直时间轴轨道。',
      version: '1.0.0',
      capabilities: ['内置 Slot 极限', 'SVG 进度环', '垂直时间轴'],
      preview: { canvas: '#0f172a', surface: '#0c4a6e', accent: '#38bdf8', text: '#e0f2fe' },
    },
    load: async () => (await import('./builtin/neonHudChecklist')).neonHudChecklistPack,
  },
  {
    meta: {
      id: 'amber-craft-checklist',
      category: 'taskProgress',
      taskProgressTab: 'checklist',
      name: '琥珀手账 · 纯 CSS',
      description: '外部纯 CSS 极限：不改组件结构，用横格笔记纹理、红线装订边、CSS 自动编号与荧光笔高亮打造手账外观。',
      version: '1.0.0',
      capabilities: ['纯 CSS 极限', '手账网格', '零 JS 依赖'],
      preview: { canvas: '#fffdf7', surface: '#fef3c7', accent: '#d97706', text: '#78350f' },
    },
    load: async () => (await import('./builtin/amberCraftChecklist')).amberCraftChecklistPack,
  },
  {
    meta: {
      id: 'neon-hud-pending-queue',
      category: 'taskProgress',
      taskProgressTab: 'pendingQueue',
      name: '调度发射台 · 内置 Slot',
      description: '内置极限组件重构：READY/PAUSED 状态徽章、附件总数统计、NEXT 优先轨道高亮与长文行内展开预览。',
      version: '1.0.0',
      capabilities: ['内置 Slot 极限', 'NEXT 轨道', '行内展开'],
      preview: { canvas: '#ecfeff', surface: '#e0e7ff', accent: '#06b6d4', text: '#1e1b4b' },
    },
    load: async () => (await import('./builtin/neonHudPendingQueue')).neonHudPendingQueuePack,
  },
  {
    meta: {
      id: 'amber-craft-pending-queue',
      category: 'taskProgress',
      taskProgressTab: 'pendingQueue',
      name: '赛博磁带 · 纯 CSS',
      description: '外部纯 CSS 极限：不改组件结构，用动态警示斜纹顶栏、工业等宽序号与左轨悬停抬升重构队列质感。',
      version: '1.0.0',
      capabilities: ['纯 CSS 极限', '动态斜纹', '零 JS 依赖'],
      preview: { canvas: '#fffbeb', surface: '#18181b', accent: '#f59e0b', text: '#78350f' },
    },
    load: async () => (await import('./builtin/amberCraftPendingQueue')).amberCraftPendingQueuePack,
  },

  // ========== 互动卡片 (interactionCard) ==========
  {
    meta: {
      id: 'amber-guard-approval',
      category: 'interactionCard',
      interactionTab: 'approval',
      name: '琥珀警戒审批卡',
      description: '暖琥珀渐变背景搭配顶部斜纹警戒条与深色终端命令框，突出风险操作辨识度。',
      version: '1.0.0',
      capabilities: ['琥珀警戒', '渐变按钮', '审批卡片 Slot'],
      preview: { canvas: '#fffbeb', surface: '#fef3c7', accent: '#f59e0b', text: '#78350f' },
    },
    load: async () => (await import('./builtin/amberGuardApproval')).amberGuardApprovalPack,
  },
  {
    meta: {
      id: 'cyber-aurora-approval',
      category: 'interactionCard',
      interactionTab: 'approval',
      name: '赛博极光审批卡',
      description: '青蓝与靛紫极光渐变毛玻璃背景，搭配霓虹顶栏光束与渐变操作按钮。',
      version: '1.0.0',
      capabilities: ['极光毛玻璃', '霓虹光束', '审批卡片 Slot'],
      preview: { canvas: '#eef2ff', surface: '#e0e7ff', accent: '#06b6d4', text: '#1e1b4b' },
    },
    load: async () => (await import('./builtin/cyberAuroraApproval')).cyberAuroraApprovalPack,
  },
  {
    meta: {
      id: 'emerald-blueprint-plan',
      category: 'interactionCard',
      interactionTab: 'plan',
      name: '翡翠蓝图计划卡',
      description: '工程蓝图细网格纹理背景搭配翡翠绿主题徽章与实心操作按钮，架构感十足。',
      version: '1.0.0',
      capabilities: ['蓝图网格', '翡翠主题', '计划卡片 Slot'],
      preview: { canvas: '#ecfdf5', surface: '#d1fae5', accent: '#10b981', text: '#064e3b' },
    },
    load: async () => (await import('./builtin/emeraldBlueprintPlan')).emeraldBlueprintPlanPack,
  },
  {
    meta: {
      id: 'sunset-editorial-plan',
      category: 'interactionCard',
      interactionTab: 'plan',
      name: '暖阳手账计划卡',
      description: '珊瑚橙落日渐变纸张质感搭配左侧书签饰条与内嵌 Markdown 正文，阅读体验温润鲜明。',
      version: '1.0.0',
      capabilities: ['落日渐变', '内嵌正文', '计划卡片 Slot'],
      preview: { canvas: '#fff1f2', surface: '#ffe4e6', accent: '#f43f5e', text: '#881337' },
    },
    load: async () => (await import('./builtin/sunsetEditorialPlan')).sunsetEditorialPlanPack,
  },
  {
    meta: {
      id: 'rpg-quest-choice',
      category: 'interactionCard',
      interactionTab: 'choice',
      name: '剧情抉择任务卡',
      description: 'RPG 游戏对话抉择框风格，耀金边框配字母快捷键徽章与金色选中微光。',
      version: '1.0.0',
      capabilities: ['剧情抉择', '字母角标', '选择卡片 Slot'],
      preview: { canvas: '#fffbeb', surface: '#fef3c7', accent: '#f59e0b', text: '#78350f' },
    },
    load: async () => (await import('./builtin/rpgQuestChoice')).rpgQuestChoicePack,
  },
  {
    meta: {
      id: 'neon-pill-choice',
      category: 'interactionCard',
      interactionTab: 'choice',
      name: '霓虹胶囊矩阵卡',
      description: '双列响应式胶囊网格配顶部步骤点阵进度条，打破传统长条单选排版。',
      version: '1.0.0',
      capabilities: ['双列矩阵', '点阵进度', '选择卡片 Slot'],
      preview: { canvas: '#ecfeff', surface: '#e0e7ff', accent: '#06b6d4', text: '#1e1b4b' },
    },
    load: async () => (await import('./builtin/neonPillChoice')).neonPillChoicePack,
  },

  // ========== 消息与过程流 (chatMessage) ==========
  {
    meta: {
      id: 'terminal-tui-user-message',
      category: 'chatMessage',
      chatMessageTab: 'userMessage',
      name: '棱镜指令胶囊 · 内置 Slot',
      description: '内置极限组件重构：毛玻璃微光提问卡，支持长文折叠收起、字数统计与圆角交互操作胶囊。',
      version: '1.0.0',
      capabilities: ['内置 Slot 极限', '毛玻璃胶囊', '长文折叠'],
      preview: { canvas: '#09090b', surface: '#18181b', accent: '#38bdf8', text: '#f4f4f5' },
    },
    load: async () => (await import('./builtin/terminalTuiUserMessage')).terminalTuiUserMessagePack,
  },
  {
    meta: {
      id: 'cyber-wireframe-user-message',
      category: 'chatMessage',
      chatMessageTab: 'userMessage',
      name: '赛博线框输入 · 纯 CSS',
      description: '外部纯 CSS 极限：零 JS 依赖，用等宽直角线框、强调色左轨与 `> USER_INPUT` 角标重构用户气泡。',
      version: '1.0.0',
      capabilities: ['纯 CSS 极限', '赛博线框', '零 JS 依赖'],
      preview: { canvas: '#09090b', surface: '#111827', accent: '#38bdf8', text: '#e2e8f0' },
    },
    load: async () => (await import('./builtin/cyberWireframeUserMessage')).cyberWireframeUserMessagePack,
  },
  {
    meta: {
      id: 'terminal-tui-message-stream',
      category: 'chatMessage',
      chatMessageTab: 'messageItem',
      name: '星轨智核流 · 内置 Slot',
      description: '内置极限组件重构：悬浮流式响应卡，支持富文本/源码一键切换、实时字符计数与可展开 Token 明细底栏。',
      version: '1.0.0',
      capabilities: ['内置 Slot 极限', '源码切换', 'Token 明细'],
      preview: { canvas: '#09090b', surface: '#18181b', accent: '#10b981', text: '#ecfdf5' },
    },
    load: async () => (await import('./builtin/terminalTuiMessageStream')).terminalTuiMessageStreamPack,
  },
  {
    meta: {
      id: 'cyber-wireframe-message-stream',
      category: 'chatMessage',
      chatMessageTab: 'messageItem',
      name: '遥测线框正文 · 纯 CSS',
      description: '外部纯 CSS 极限：零 JS 依赖，为消息列表项增加左侧强调导轨、等宽正文流排版与锐角代码块边框。',
      version: '1.0.0',
      capabilities: ['纯 CSS 极限', '导轨排版', '零 JS 依赖'],
      preview: { canvas: '#0a0a0c', surface: '#141418', accent: '#6366f1', text: '#f8fafc' },
    },
    load: async () => (await import('./builtin/cyberWireframeMessageStream')).cyberWireframeMessageStreamPack,
  },
  {
    meta: {
      id: 'terminal-tui-thought',
      category: 'chatMessage',
      chatMessageTab: 'processThought',
      name: '思维星图卡 · 内置 Slot',
      description: '内置极限组件重构：柔和毛玻璃思考卡片，带呼吸光斑、行数徽章与流式悬浮「回到底部 ↓」入口。',
      version: '1.0.0',
      capabilities: ['内置 Slot 极限', '毛玻璃卡片', '悬浮贴底'],
      preview: { canvas: '#09090b', surface: '#0f172a', accent: '#38bdf8', text: '#e0f2fe' },
    },
    load: async () => (await import('./builtin/terminalTuiThought')).terminalTuiThoughtPack,
  },
  {
    meta: {
      id: 'cyber-wireframe-thought',
      category: 'chatMessage',
      chatMessageTab: 'processThought',
      name: '虚线终端思考 · 纯 CSS',
      description: '外部纯 CSS 极限：零 JS 依赖，用虚线终端边框与 `--lx-info` 左侧导轨打造沉降式思考区。',
      version: '1.0.0',
      capabilities: ['纯 CSS 极限', '终端井', '零 JS 依赖'],
      preview: { canvas: '#09090b', surface: '#111827', accent: '#38bdf8', text: '#bae6fd' },
    },
    load: async () => (await import('./builtin/cyberWireframeThought')).cyberWireframeThoughtPack,
  },
  {
    meta: {
      id: 'terminal-tui-tool',
      category: 'chatMessage',
      chatMessageTab: 'processTool',
      name: '工坊执行卡片 · 内置 Slot',
      description: '内置极限组件重构：动态状态信标 + 可视化 Diff 比例条 + 支持「输出/入参」标签切换的详情抽屉。',
      version: '1.0.0',
      capabilities: ['内置 Slot 极限', 'Diff 比例条', '双标签抽屉'],
      preview: { canvas: '#09090b', surface: '#18181b', accent: '#f59e0b', text: '#fef3c7' },
    },
    load: async () => (await import('./builtin/terminalTuiTool')).terminalTuiToolPack,
  },
  {
    meta: {
      id: 'cyber-wireframe-tool',
      category: 'chatMessage',
      chatMessageTab: 'processTool',
      name: '线框指令行 · 纯 CSS',
      description: '外部纯 CSS 极限：零 JS 依赖，为工具调用行注入等宽排版、沉降底色与悬停左侧强调导轨。',
      version: '1.0.0',
      capabilities: ['纯 CSS 极限', '线框指令', '零 JS 依赖'],
      preview: { canvas: '#09090b', surface: '#18181b', accent: '#22d3ee', text: '#f4f4f5' },
    },
    load: async () => (await import('./builtin/cyberWireframeTool')).cyberWireframeToolPack,
  },
  {
    meta: {
      id: 'terminal-tui-sub-agent',
      category: 'chatMessage',
      chatMessageTab: 'processSubAgent',
      name: '协同矩阵 HUD · 内置 Slot',
      description: '内置极限组件重构：径向微光多代理协同面板，展示完成进度计数与可悬停抬升的成员状态节点。',
      version: '1.0.0',
      capabilities: ['内置 Slot 极限', '协同矩阵', '状态节点'],
      preview: { canvas: '#09090b', surface: '#0f172a', accent: '#10b981', text: '#d1fae5' },
    },
    load: async () => (await import('./builtin/terminalTuiSubAgent')).terminalTuiSubAgentPack,
  },
  {
    meta: {
      id: 'cyber-wireframe-sub-agent',
      category: 'chatMessage',
      chatMessageTab: 'processSubAgent',
      name: '网格进程条 · 纯 CSS',
      description: '外部纯 CSS 极限：零 JS 依赖，将子代理协同卡片重构为直角工业网格边框与等宽成员标签。',
      version: '1.0.0',
      capabilities: ['纯 CSS 极限', '工业网格', '零 JS 依赖'],
      preview: { canvas: '#0a0a0c', surface: '#141418', accent: '#38bdf8', text: '#f8fafc' },
    },
    load: async () => (await import('./builtin/cyberWireframeSubAgent')).cyberWireframeSubAgentPack,
  },
  ...createLiquidGlassSubTabEntries<TaskProgressTab>(
    'taskProgress',
    'taskProgressTab',
    [
      { key: 'background', id: 'liquid-glass-tp-bg', label: '后台任务' },
      { key: 'checklist', id: 'liquid-glass-tp-checklist', label: '任务清单' },
      { key: 'pendingQueue', id: 'liquid-glass-tp-queue', label: '待发送队列' },
    ],
    'liquidGlassTaskProgressPack',
  ),
  ...createLiquidGlassSubTabEntries<InteractionCardTab>(
    'interactionCard',
    'interactionTab',
    [
      { key: 'approval', id: 'liquid-glass-ic-approval', label: '审批卡片' },
      { key: 'plan', id: 'liquid-glass-ic-plan', label: '计划卡片' },
      { key: 'choice', id: 'liquid-glass-ic-choice', label: '选择卡片' },
    ],
    'liquidGlassInteractionCardPack',
  ),
  ...createLiquidGlassSubTabEntries<ChatMessageTab>(
    'chatMessage',
    'chatMessageTab',
    [
      { key: 'userMessage', id: 'liquid-glass-cm-user', label: '用户气泡' },
      { key: 'messageItem', id: 'liquid-glass-cm-item', label: '消息流' },
      { key: 'processThought', id: 'liquid-glass-cm-thought', label: '思考过程' },
      { key: 'processTool', id: 'liquid-glass-cm-tool', label: '工具调用' },
      { key: 'processSubAgent', id: 'liquid-glass-cm-subagent', label: '子代理' },
    ],
    'liquidGlassChatMessagePack',
  ),
]);

/** 按 id 查找内置扩展包；找不到返回 undefined。 */
export function findOfficialPack(packId: string): OfficialPackEntry | undefined {
  return OFFICIAL_PACKS.find(entry => entry.meta.id === packId);
}

/** 按分类过滤官方扩展包列表。 */
export function listOfficialPacksByCategory(category: OfficialPackCategory): readonly OfficialPackEntry[] {
  return OFFICIAL_PACKS.filter(entry => entry.meta.category === category);
}
