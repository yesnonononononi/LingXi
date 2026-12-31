import {defineStore} from 'pinia';
import {computed, ref} from 'vue';
import {syncBrowserSettings, syncBrowserUaSanitization, syncDesktopBehavior} from '../utils/platform';
import type {BrowserSettings, BrowserSettingsPatch} from '../types/browserSettings';
import {DEFAULT_BROWSER_SETTINGS, normalizeBrowserSettings} from '../types/browserSettings';
import type {CollectUrl} from '../types/collectUrl';
import {clearLegacyCollectUrls, normalizeCollectUrls, readLegacyCollectUrls} from '../types/collectUrl';
import {UserConfigAPI} from '../services/userConfig';
import {AgentAPI} from '../services/agent';
import {notifySettingsChanged} from '../services/settingsBroadcast';
import {isOk} from '../utils/api';
import {t} from '../i18n';
import type {ContextWindowPreset, FontScalePreset, TranscriptionMode} from '../utils/enum';
import {
    CONTEXT_WINDOW_TOKENS,
    normalizeContextWindow,
    normalizeFontScale,
    normalizePermissionMode,
    normalizeReasoningEffort,
    normalizeTranscriptionMode,
    normalizeWorkspaceEnvType,
} from '../utils/enum';
import type {
    AgentPermissionMode,
    AgentVO,
    ReasoningEffort,
    UserConfigVO,
    WorkspaceEnvType,
} from '../types/chat';
import {useFontScale} from '../composables/useFontScale';
import {DEFAULT_PROFILE_STATS, resolveProfileStats, type ProfileStatsConfig} from '../types/tokenUsage';

/**
 * 局部更新失败时的字段级回滚：只把本次 patch 涉及的键写回改动前的值，其余键保留乐观结果。
 *
 * @param current 乐观写入后的当前值
 * @param previous 改动前的快照
 * @param patch 本次提交的字段集合，决定哪些键需要回滚
 */
function rollbackPatchedFields<T extends object>(current: T, previous: T, patch: Partial<T>): T {
  const next: T = {...current};
  for (const key of Object.keys(patch) as Array<keyof T>) {
    Object.assign(next, {[key]: previous[key]});
  }
  return next;
}

/**
 * UserConfigStore：全局配置的唯一真源。
 *
 * <p>对应后端单例表 {@code user_configs}（固定 {@code id=1}）。此前同一份配置散落在
 * useChatWorkspace / useReasoningEffort / useGeneralTab / WorkspaceModal 四处，
 * 各自独立读后端、各自维护本地 ref，互不同步 —— 本 store 是收口点。</p>
 *
 * <p><b>读写约定</b>：读全部走这里；写走 {@link patch} 的乐观更新（先改本地、再 PUT），
 * 失败回滚到写前值并返回 false，由调用方决定提示文案。所有字段都由本 store 落库，
 * 组件不要自行调 {@link UserConfigAPI.updateCurrent}。</p>
 */
export const useUserConfigStore = defineStore('userConfig', () => {
  /** 是否已从后端成功载入过一次。 */
  const loaded = ref(false);
  /** 载入失败时的可见文案（区别于「确实为空」）。 */
  const loadError = ref('');
  /** 正在保存的字段名集合：用于禁用交互，避免连点打并发请求。 */
  const savingKeys = ref(new Set<string>());

  const modelId = ref<string | number | null>(null);
  /**
   * 权限档位（安全中心的「权限档位」与输入区三档上拉框读的都是它）。
   *
   * <p>档位是 Agent 粒度的属性：这一份就是内置默认智能体（未指定执行体时由它执行）的档位，
   * 全局设置里不再单独存一份。Plan / Ask 只读意图由后端收口为只读审阅。</p>
   */
  const permissionMode = ref<AgentPermissionMode>('APPROVAL_REQUIRED');
  /** 默认智能体的标识：写权限档位改的是它那条记录。 */
  let defaultAgentId: string | number | null = null;
  const reasoningEffort = ref<ReasoningEffort>('low');
  const maxTokens = ref<number | null>(null);
  const planMaxReminders = ref<number>(3);
  const envType = ref<WorkspaceEnvType>('SAND_BOX');
  const renderTheme = ref<'LIGHT' | 'DARK'>('LIGHT');
  /** 数据存储目录（后端已解析成生效值，直接展示即可）。 */
  const dataDir = ref<string>('');
  /** 技能根目录（同上）；空表示未启用 Skill。 */
  const skillDir = ref<string>('');
  /** 是否把全局技能清单（~/.agents/skills）一并当技能根；后端缺省开启。 */
  const loadGlobalSkills = ref<boolean>(true);
  /** 团队最大成员数（同上）。 */
  const teamSize = ref<number | null>(null);
  /**
   * 通用子代理委派模式（全局开关，后端 user_configs.sub_agent_mode）。
   *
   * <p>开启后非团队会话的根执行可以用 `call_sub_agent` 委派给标记为通用的 Agent；
   * 团队会话走团队名单，不受这里影响。</p>
   */
  const subAgentMode = ref<boolean>(false);
  const browserUaSanitization = ref<boolean>(false);
  /** 应用运行期间是否阻止系统休眠（后端 settings.json 的 desktop.keepAwake）。 */
  const keepAwake = ref<boolean>(false);
  /** 关闭主窗口时是否隐藏到托盘（后端 settings.json 的 desktop.hideOnClose）；关闭则点关闭按钮直接退出。 */
  const hideOnClose = ref<boolean>(true);
  const browserSettings = ref<BrowserSettings>({...DEFAULT_BROWSER_SETTINGS});
  /** 网址收藏列表（后端 settings.json 的 browser.collectUrls）；未收藏时为空数组。 */
  const collectUrls = ref<CollectUrl[]>([]);
  /** 执行收口后是否旁路自动沉淀记忆（后端 user_configs.auto_memory_distill）。 */
  const autoMemoryDistill = ref<boolean>(false);
  /** 项目 wiki 目录最多展示的篇数（后端已归一，缺省 30）。 */
  const wikiMaxEntries = ref<number | null>(null);
  /** 单篇项目 wiki 的高水位 token 上限（后端已归一，缺省 3000）。 */
  const wikiMaxTokens = ref<number | null>(null);
  /** 文本旁路模型（关联 model_config.id）；null 表示未配置，所有旁路功能一律跳过。 */
  const bypassModelId = ref<string | number | null>(null);
  /** 旁路调用的思考强度；'' 表示沿用全局思考强度（后端 bypassReasoningEffort 为 null）。 */
  const bypassReasoningEffort = ref<ReasoningEffort | ''>('');
  /** 旁路开关：上下文压缩。 */
  const bypassCompaction = ref<boolean>(false);
  /** 旁路开关：指令预测。 */
  const bypassPrediction = ref<boolean>(false);
  /** 旁路开关：会话命名。 */
  const bypassSessionNaming = ref<boolean>(false);
  const imageModelId = ref<string | number | null>(null);
  const imageGenerationMaxCalls = ref<number | null>(null);
  /** 朗读（语音合成）模型；null 表示未配置，朗读按钮据此置灰。 */
  const speechModelId = ref<string | number | null>(null);
  /** 语音朗读模式：CLOUD（云端）或 LOCAL（这台电脑）。 */
  const speechMode = ref<TranscriptionMode>('CLOUD');
  /** 本地语音朗读模型 ID；null 表示未选中。 */
  const localSpeechModelId = ref<string | null>(null);
  /** 语音输入（语音转文字）模型；null 表示未配置，麦克风据此置灰。 */
  const transcriptionModelId = ref<string | number | null>(null);
  /** 语音识别模式：CLOUD（云端）或 LOCAL（这台电脑）。 */
  const transcriptionMode = ref<TranscriptionMode>('CLOUD');
  /** 本地语音识别模型 ID；null 表示未选中。 */
  const localTranscriptionModelId = ref<string | null>(null);
  /** 识别语言代码；null 表示自动检测。 */
  const transcriptionLanguage = ref<string | null>(null);
  /** 普通模型请求是否流式输出；后端在缺省时归一为 true。 */
  const streamChat = ref<boolean>(true);
  /** 模型调用最大重试次数；后端已归一（未设置为 3），0 表示不重试。 */
  const modelMaxRetries = ref<number>(3);
  /** 相邻两次重放的最长等待间隔（毫秒）；后端已归一（未设置为 10000）。 */
  const modelMaxRetryDelayMs = ref<number>(10000);
  /** 插件启停与 single 槽位仲裁偏好 JSON。 */
  const pluginPrefsJson = ref<string | null>(null);
  /** 用量统计偏好（settings.json 的 profileStats 分组）：统计口径、热力图展示与单日提醒阈值。 */
  const profileStats = ref<ProfileStatsConfig>({...DEFAULT_PROFILE_STATS});
  /** 数据目录已改但本进程还没重启：为 true 时界面必须提示重启并拦住继续对话。 */
  const dataDirRestartRequired = ref(false);
  /**
   * 全局字号档位（后端 user_configs.font_scale 的真源镜像）。
   *
   * <p>store 是**后端真源**，`useFontScale` 是**渲染应用层**：两边各自只做一件事，
   * 由 {@link applyFontScaleToDocument} 单向把档位翻译成缩放倍数，避免两处各写一份默认值。</p>
   */
  const fontScale = ref<FontScalePreset>('MEDIUM');
  /**
   * 上下文窗口档位（后端 user_configs.context_window 的真源镜像）。
   *
   * <p>它决定一次模型请求的输入预算：换档位只影响之后的执行，已发出的请求仍按自己的窗口跑；
   * 用量环的分母按当前档位算，见 {@link contextWindowTokens}。</p>
   */
  const contextWindow = ref<ContextWindowPreset>('256k');
  /** 当前档位换算出的输入预算（token）：上下文用量环的分母。 */
  const contextWindowTokens = computed(() => CONTEXT_WINDOW_TOKENS[contextWindow.value]);

  /**
   * 已落库的思考强度（与 {@link reasoningEffort} 区分）。
   *
   * <p>{@link reasoningEffort} 会被乐观更新抢在请求之前，这个字段记「后端确认过的值」，
   * 是失败回滚的依据，也是连续调整时判断是否追平的基准。</p>
   */
  let persistedEffort: ReasoningEffort = 'low';

  /**
   * 思考强度是否可交互。
   *
   * <p>未载入完成或正在保存时为 true —— 输入区的滑块据此禁用，避免在未知真值上操作。</p>
   */
  const reasoningEffortPending = computed(
    () => !loaded.value || savingKeys.value.has('reasoningEffort'),
  );

  /**
   * 字号下拉是否不可交互。
   *
   * <p>与 {@link reasoningEffortPending} 同构：未载入完成时下拉显示的是本地兜底档而非后端真值，
   * 正在保存时连点会打出并发请求。两者都会让用户误以为「选了没生效」。</p>
   */
  const fontScalePending = computed(
    () => !loaded.value || savingKeys.value.has('fontScale'),
  );

  /** 防止计算机休眠开关是否不可交互：按字段隔离，避免切换其中一个开关时另一个跟着置灰闪烁。 */
  const keepAwakePending = computed(
    () => !loaded.value || savingKeys.value.has('keepAwake'),
  );
  /** 关闭时隐藏到托盘开关是否不可交互。 */
  const hideOnClosePending = computed(
    () => !loaded.value || savingKeys.value.has('hideOnClose'),
  );

  /**
   * 上下文窗口档位是否可交互。
   *
   * <p>与 {@link reasoningEffortPending} 同构：未载入完成时菜单显示的是本地默认档而非后端真值，
   * 正在保存时连点会打出并发请求。</p>
   */
  const contextWindowPending = computed(
    () => !loaded.value || savingKeys.value.has('contextWindow'),
  );

  /**
   * 把当前档位应用到渲染层（`--lx-font-scale`）。
   *
   * <p><b>单向数据流</b>：本函数是 store → 渲染的唯一驱动点，`applyConfig`（载入/回读）与
   * `writeField`（乐观更新与失败回滚都会走它）各调用一次。不在设置页里另调一次
   * `useFontScale`，否则回滚路径会漏（回滚改的是 store 值，不会经过设置页的点击处理器）。</p>
   */
  const applyFontScaleToDocument = (): void => {
    useFontScale().setPreset(fontScale.value);
  };

  /**
   * 用一份 VO 覆盖全部字段（载入与回滚共用）。
   *
   * <p>枚举一律过 {@code utils/enum} 的规范化函数，不做 {@code as} 强转：
   * 后端下发值一旦出现大小写/空格偏差，强转会把非法值写进状态。</p>
   */
  const applyConfig = (config?: UserConfigVO | null): void => {
    modelId.value = config?.modelId ?? null;
    reasoningEffort.value = normalizeReasoningEffort(config?.reasoningEffort, 'low') ?? 'low';
    persistedEffort = reasoningEffort.value;
    maxTokens.value = config?.maxTokens ?? null;
    planMaxReminders.value = config?.planMaxReminders ?? 3;
    // NONE = 未设置，语义上不同于沙箱，界面据此显示「未知」而不是假装沙箱
    envType.value = normalizeWorkspaceEnvType(config?.type) ?? 'NONE';
    renderTheme.value = String(config?.renderTheme).toUpperCase() === 'DARK' ? 'DARK' : 'LIGHT';
    dataDir.value = config?.dataDir ?? '';
    skillDir.value = config?.skillDir ?? '';
    loadGlobalSkills.value = config?.loadGlobalSkills !== false;
    teamSize.value = config?.teamSize ?? null;
    subAgentMode.value = config?.subAgentMode === true;
    browserUaSanitization.value = config?.browserUaSanitization === true;
    syncBrowserUaSanitization(browserUaSanitization.value);
    browserSettings.value = normalizeBrowserSettings(config?.browserSettings);
    syncBrowserSettings(browserSettings.value);
    collectUrls.value = normalizeCollectUrls(config?.collectUrls);
    autoMemoryDistill.value = config?.autoMemoryDistill === true;
    wikiMaxEntries.value = config?.wikiMaxEntries ?? null;
    wikiMaxTokens.value = config?.wikiMaxTokens ?? null;
    bypassModelId.value = config?.bypassModelId ?? null;
    bypassReasoningEffort.value = normalizeReasoningEffort(config?.bypassReasoningEffort) ?? '';
    bypassCompaction.value = config?.bypassCompaction === true;
    bypassPrediction.value = config?.bypassPrediction === true;
    bypassSessionNaming.value = config?.bypassSessionNaming === true;
    imageModelId.value = config?.imageModelId ?? null;
    imageGenerationMaxCalls.value = config?.imageGenerationMaxCalls ?? null;
    speechModelId.value = config?.speechModelId ?? null;
    speechMode.value = normalizeTranscriptionMode(config?.speechMode);
    localSpeechModelId.value = config?.localSpeechModelId ?? null;
    transcriptionModelId.value = config?.transcriptionModelId ?? null;
    transcriptionMode.value = normalizeTranscriptionMode(config?.transcriptionMode);
    localTranscriptionModelId.value = config?.localTranscriptionModelId ?? null;
    transcriptionLanguage.value = config?.transcriptionLanguage ?? null;
    streamChat.value = config?.streamChat !== false;
    modelMaxRetries.value = config?.modelMaxRetries ?? 3;
    modelMaxRetryDelayMs.value = config?.modelMaxRetryDelayMs ?? 10000;
    pluginPrefsJson.value = config?.pluginPrefsJson ?? null;
    profileStats.value = resolveProfileStats(config?.profileStats);
    dataDirRestartRequired.value = config?.dataDirRestartRequired === true;
    // 非法/缺省一律回落 MEDIUM（后端虽已归一，前端仍要能吃住脏数据而不把界面撑坏）
    fontScale.value = normalizeFontScale(config?.fontScale, 'MEDIUM') ?? 'MEDIUM';
    applyFontScaleToDocument();
    contextWindow.value = normalizeContextWindow(config?.contextWindow);
    // 桌面宿主行为：默认值与后端归一保持一致（防休眠关、关闭隐藏到托盘开）。
    keepAwake.value = config?.keepAwake === true;
    hideOnClose.value = config?.hideOnClose !== false;
    syncDesktopBehavior({keepAwake: keepAwake.value, hideOnClose: hideOnClose.value});
  };

  /**
   * 用默认智能体记录对齐权限档位。
   *
   * <p>档位过规范化：后端下发未知值时宁可拒死也不能强转把脏值写进状态（界面会显示一个无法运行的档）。</p>
   */
  const applyDefaultAgent = (agent: AgentVO): void => {
    defaultAgentId = agent.id;
    const raw = agent.permissionMode;
    const normalized = normalizePermissionMode(raw);
    if ((typeof raw === 'string' ? raw.trim() !== '' : raw != null) && !normalized) {
      throw new Error(`后端返回未知权限档位: ${String(raw)}`);
    }
    permissionMode.value = normalized ?? 'APPROVAL_REQUIRED';
  };

  /** 拉一次默认智能体（权限档位的真源）。 */
  const loadDefaultAgent = async (): Promise<void> => {
    const result = await AgentAPI.defaultAgent();
    if (!isOk(result.code) || !result.data) throw new Error(t('config.readFailed'));
    applyDefaultAgent(result.data);
  };

  /**
   * 与后端重新对齐已落库的设置。
   *
   * <p>设置在服务端只有一份，但每个窗口各持一份镜像：另一个窗口改档位后，本窗口的滑杆会继续
   * 显示旧值，而真正生效的是新值 —— 显示与实际不一致，比没有显示更坏。</p>
   *
   * <p><b>保存中一律跳过</b>：此时本地值领先于后端（乐观更新），回读会把用户刚选的档位打回去。
   * 未载入完成也跳过——那是 {@link load} 的职责。</p>
   */
  const reconcile = async (): Promise<void> => {
    if (!loaded.value || savingKeys.value.size > 0) return;
    try {
      const [result, defaultAgentResult] = await Promise.all([
        UserConfigAPI.current(),
        AgentAPI.defaultAgent(),
      ]);
      if (!isOk(result.code)) return;
      // 回读期间用户可能已经开始改下一项：这时整份覆盖会丢掉他的选择。
      if (savingKeys.value.size > 0) return;
      applyConfig(result.data);
      if (isOk(defaultAgentResult.code) && defaultAgentResult.data) applyDefaultAgent(defaultAgentResult.data);
    } catch (error) {
      // 对齐失败不打扰用户：本地值仍可用，下一次焦点/广播还会再来一次。
      console.error('回读全局配置失败:', error);
    }
  };

  /** 从后端拉一次全量配置。同一时刻只允许一个在途请求，避免重复回表。 */
  let loading: Promise<boolean> | null = null;
  const load = async (force = false): Promise<boolean> => {
    if (loading) return loading;
    if (loaded.value && !force) return true;
    loading = (async () => {
      loadError.value = '';
      try {
        const result = await UserConfigAPI.current();
                if (!isOk(result.code)) throw new Error(t('config.readFailed'));
        applyConfig(result.data);
        // 权限档位在默认智能体记录上，随同一轮载入对齐（未知档位由 applyDefaultAgent 拒掉）。
        await loadDefaultAgent();
        loaded.value = true;
        await adoptLegacyCollectUrls();
        return true;
      } catch (error) {
        console.error('载入全局配置失败:', error);
        loadError.value = t('config.loadFailed');
        return false;
      } finally {
        loading = null;
      }
    })();
    return loading;
  };

  /**
   * 可乐观更新的字段名集合。
   *
   * <p>键刻意用 store 自己的字段名而不是后端字段名 —— 后端把环境类型叫 {@code type}、
   * store 叫 {@code envType}，用后端名做键必然出现「键值对不上」的静默 bug。</p>
   */
  type PatchableField =
    | 'modelId'
    | 'permissionMode'
    | 'reasoningEffort'
    | 'maxTokens'
    | 'planMaxReminders'
    | 'envType'
    | 'renderTheme'
    | 'dataDir'
    | 'skillDir'
    | 'loadGlobalSkills'
    | 'teamSize'
    | 'subAgentMode'
    | 'browserUaSanitization'
    | 'keepAwake'
    | 'hideOnClose'
    | 'collectUrls'
    | 'autoMemoryDistill'
    | 'wikiMaxEntries'
    | 'wikiMaxTokens'
    | 'bypassModelId'
    | 'bypassReasoningEffort'
    | 'bypassCompaction'
    | 'bypassPrediction'
    | 'bypassSessionNaming'
    | 'imageModelId'
    | 'imageGenerationMaxCalls'
    | 'speechModelId'
    | 'speechMode'
    | 'localSpeechModelId'
    | 'transcriptionModelId'
    | 'transcriptionMode'
    | 'localTranscriptionModelId'
    | 'transcriptionLanguage'
    | 'streamChat'
    | 'modelMaxRetries'
    | 'modelMaxRetryDelayMs'
    | 'pluginPrefsJson'
    | 'profileStats'
    | 'fontScale'
    | 'contextWindow';

  /** 读某字段的当前值（回滚快照用）。 */
  const readField = (field: PatchableField): unknown => {
    switch (field) {
      case 'modelId': return modelId.value;
      case 'permissionMode': return permissionMode.value;
      case 'reasoningEffort': return reasoningEffort.value;
      case 'maxTokens': return maxTokens.value;
      case 'planMaxReminders': return planMaxReminders.value;
      case 'envType': return envType.value;
      case 'renderTheme': return renderTheme.value;
      case 'dataDir': return dataDir.value;
      case 'skillDir': return skillDir.value;
      case 'loadGlobalSkills': return loadGlobalSkills.value;
      case 'teamSize': return teamSize.value;
      case 'subAgentMode': return subAgentMode.value;
      case 'browserUaSanitization': return browserUaSanitization.value;
      case 'keepAwake': return keepAwake.value;
      case 'hideOnClose': return hideOnClose.value;
      case 'collectUrls': return collectUrls.value;
      case 'autoMemoryDistill': return autoMemoryDistill.value;
      case 'wikiMaxEntries': return wikiMaxEntries.value;
      case 'wikiMaxTokens': return wikiMaxTokens.value;
      case 'bypassModelId': return bypassModelId.value;
      case 'bypassReasoningEffort': return bypassReasoningEffort.value;
      case 'bypassCompaction': return bypassCompaction.value;
      case 'bypassPrediction': return bypassPrediction.value;
      case 'bypassSessionNaming': return bypassSessionNaming.value;
      case 'imageModelId': return imageModelId.value;
      case 'imageGenerationMaxCalls': return imageGenerationMaxCalls.value;
      case 'speechModelId': return speechModelId.value;
      case 'speechMode': return speechMode.value;
      case 'localSpeechModelId': return localSpeechModelId.value;
      case 'transcriptionModelId': return transcriptionModelId.value;
      case 'transcriptionMode': return transcriptionMode.value;
      case 'localTranscriptionModelId': return localTranscriptionModelId.value;
      case 'transcriptionLanguage': return transcriptionLanguage.value;
      case 'streamChat': return streamChat.value;
      case 'modelMaxRetries': return modelMaxRetries.value;
      case 'modelMaxRetryDelayMs': return modelMaxRetryDelayMs.value;
      case 'pluginPrefsJson': return pluginPrefsJson.value;
      case 'profileStats': return profileStats.value;
      case 'fontScale': return fontScale.value;
      case 'contextWindow': return contextWindow.value;
    }
  };

  /** 写某字段（乐观更新与回滚共用同一条路径）。 */
  const writeField = (field: PatchableField, value: unknown): void => {
    switch (field) {
      case 'modelId': modelId.value = value as string | number | null; break;
      case 'permissionMode': permissionMode.value = value as AgentPermissionMode; break;
      case 'reasoningEffort': reasoningEffort.value = value as ReasoningEffort; break;
      case 'maxTokens': maxTokens.value = value as number | null; break;
      case 'planMaxReminders': planMaxReminders.value = value as number; break;
      case 'envType': envType.value = value as WorkspaceEnvType; break;
      case 'renderTheme': renderTheme.value = value as 'LIGHT' | 'DARK'; break;
      case 'dataDir': dataDir.value = value as string; break;
      case 'skillDir': skillDir.value = value as string; break;
      case 'loadGlobalSkills': loadGlobalSkills.value = value as boolean; break;
      case 'teamSize': teamSize.value = value as number | null; break;
      case 'subAgentMode': subAgentMode.value = value as boolean; break;
      case 'browserUaSanitization':
        browserUaSanitization.value = value as boolean;
        syncBrowserUaSanitization(browserUaSanitization.value);
        break;
      case 'keepAwake': keepAwake.value = value as boolean; break;
      case 'hideOnClose': hideOnClose.value = value as boolean; break;
      case 'collectUrls': collectUrls.value = value as CollectUrl[]; break;
      case 'autoMemoryDistill': autoMemoryDistill.value = value as boolean; break;
      case 'wikiMaxEntries': wikiMaxEntries.value = value as number | null; break;
      case 'wikiMaxTokens': wikiMaxTokens.value = value as number | null; break;
      case 'bypassModelId': bypassModelId.value = value as string | number | null; break;
      case 'bypassReasoningEffort': bypassReasoningEffort.value = value as ReasoningEffort | ''; break;
      case 'bypassCompaction': bypassCompaction.value = value as boolean; break;
      case 'bypassPrediction': bypassPrediction.value = value as boolean; break;
      case 'bypassSessionNaming': bypassSessionNaming.value = value as boolean; break;
      case 'imageModelId': imageModelId.value = value as string | number | null; break;
      case 'imageGenerationMaxCalls': imageGenerationMaxCalls.value = value as number | null; break;
      case 'speechModelId': speechModelId.value = value as string | number | null; break;
      case 'speechMode': speechMode.value = value as TranscriptionMode; break;
      case 'localSpeechModelId': localSpeechModelId.value = value as string | null; break;
      case 'transcriptionModelId': transcriptionModelId.value = value as string | number | null; break;
      case 'transcriptionMode': transcriptionMode.value = value as TranscriptionMode; break;
      case 'localTranscriptionModelId': localTranscriptionModelId.value = value as string | null; break;
      case 'transcriptionLanguage': transcriptionLanguage.value = value as string | null; break;
      case 'streamChat': streamChat.value = value as boolean; break;
      case 'modelMaxRetries': modelMaxRetries.value = value as number; break;
      case 'modelMaxRetryDelayMs': modelMaxRetryDelayMs.value = value as number; break;
      case 'pluginPrefsJson': pluginPrefsJson.value = value as string | null; break;
      case 'profileStats': profileStats.value = value as ProfileStatsConfig; break;
      case 'fontScale': fontScale.value = value as FontScalePreset; break;
      case 'contextWindow': contextWindow.value = value as ContextWindowPreset; break;
    }
    // 字号是唯一「写状态即改渲染」的字段：乐观更新与失败回滚都必须立刻反映到 --lx-font-scale，
    // 否则回滚后界面会停留在失败的那一档（store 值与画面不一致）。
    if (field === 'fontScale') applyFontScaleToDocument();
    // 桌面宿主行为同理：乐观更新与失败回滚都要立即推到宿主，否则界面值 ≠ 实际生效值。
    if (field === 'keepAwake' || field === 'hideOnClose') {
      syncDesktopBehavior({keepAwake: keepAwake.value, hideOnClose: hideOnClose.value});
    }
  };

  /**
   * 落库后需要回读的字段。
   *
   * <p>目录类字段后端会做搬迁与路径归一（还可能带回「待重启」标记），本地乐观值
   * 与真值不一定一致，必须回读一次，否则界面会继续显示一个并不生效的路径。</p>
   */
  const reloadAfterSave: ReadonlySet<PatchableField> = new Set<PatchableField>(['dataDir', 'skillDir', 'teamSize']);


  /**
   * 思考强度的连续调整（拖动滑块）。
   *
   * <p>与 {@link patch} 的区别：拖动期间会连续触发，必须**串行并合并** ——
   * 每次都立即发请求会让先发的旧值后到、覆盖用户最后选中的档位。
   * 做法是记住所需保存的目标，保存中的请求结束后若目标又变了就续存一轮，
   * 直到追平当前值为止（{@link reasoningEffort} 一直领先于已落库值）。</p>
   *
   * @param value 用户当前选中的档位（可与已落库值不同）
   * @returns 是否已追平并保存成功
   */
  const setReasoningEffort = async (value: ReasoningEffort): Promise<boolean> => {
    if (!loaded.value) return false;

    reasoningEffort.value = value;
    // 已在保存循环里：新值会被循环尾部自动追平，这里直接返回。
    if (savingKeys.value.has('reasoningEffort')) return true;

    let ok = true;
    savingKeys.value = new Set(savingKeys.value).add('reasoningEffort');
    try {
      while (reasoningEffort.value !== persistedEffort) {
        const target = reasoningEffort.value;
        const result = await UserConfigAPI.updateCurrent({ reasoningEffort: target });
        if (!isOk(result.code)) throw new Error(t('config.effortSaveFailed'));
        persistedEffort = target;
      }
    } catch (error) {
      console.error('保存思考强度失败:', error);
      reasoningEffort.value = persistedEffort;
      ok = false;
    } finally {
      const next = new Set(savingKeys.value);
      next.delete('reasoningEffort');
      savingKeys.value = next;
    }
    // 追平后通知其它窗口回读：它们的内存镜像此刻已经落后于后端真值。
    if (ok) notifySettingsChanged();
    return ok;
  };

  /**
   * 整表保存网址收藏列表：后端做整表覆盖，收藏与取消收藏都提交完整列表。
   *
   * <p>乐观更新与失败回滚走 {@link patch} 同一条路径，调用方只看返回值。</p>
   */
  const saveCollectUrls = async (list: CollectUrl[]): Promise<boolean> => {
    return patch('collectUrls', list, {collectUrls: list});
  };

  /**
   * 旧版把书签存在 localStorage：设置行里没有收藏时整表搬一次并清掉旧键。
   *
   * <p>只在设置行为空时触发 —— 用户在新版里清空收藏后不会被旧键再灌回来。</p>
   */
  const adoptLegacyCollectUrls = async (): Promise<void> => {
    if (collectUrls.value.length > 0) return;
    const legacy = readLegacyCollectUrls();
    if (legacy.length === 0) return;
    if (await saveCollectUrls(legacy)) clearLegacyCollectUrls();
  };

  /**
   * 切换全局权限档位：它落在内置默认智能体那条记录的权限档位上（与安全中心、输入区同一处真源）。
   *
   * <p>乐观更新与失败回滚与 {@link patch} 同一条路径，调用方只看返回值。</p>
   */
  const setPermissionMode = async (mode: AgentPermissionMode): Promise<boolean> => {
    if (permissionMode.value === mode) return true;
    const previous = permissionMode.value;
    permissionMode.value = mode;
    savingKeys.value = new Set(savingKeys.value).add('permissionMode');
    try {
      let targetId = defaultAgentId;
      if (targetId == null) {
        const current = await AgentAPI.defaultAgent();
        if (!isOk(current.code) || !current.data) throw new Error(t('config.readFailed'));
        applyDefaultAgent(current.data);
        targetId = defaultAgentId;
      }
      const result = await AgentAPI.update({id: targetId as string | number, permissionMode: mode});
      if (!isOk(result.code)) throw new Error(t('config.saveFailed'));
      notifySettingsChanged();
      return true;
    } catch (error) {
      console.error('保存权限档位失败:', error);
      permissionMode.value = previous;
      return false;
    } finally {
      const next = new Set(savingKeys.value);
      next.delete('permissionMode');
      savingKeys.value = next;
    }
  };

  /**
   * 乐观更新一个字段并落库。
   *
   * <p>先改本地（界面立即响应），PUT 失败则回滚到写前值并返回 false，**不抛异常** ——
   * 调用方多数是事件处理器，抛错会变成未捕获异常。</p>
   *
   * @param field store 字段名，同时作为「正在保存」的标识
   * @param value 新值（已规范化，调用方负责）
   * @param payload 提交给后端的请求体（字段名与后端不一致时由调用方给出，如 envType → type）
   * @returns 是否保存成功
   */
  const patch = async (
    field: PatchableField,
    value: unknown,
    payload: Partial<UserConfigVO>,
  ): Promise<boolean> => {
    // 思考强度走专用通道：它有「连续拖动需串行合并」的语义，
    // 走普通 patch 会让 persistedEffort 失同步，保存循环的追平判断随之失效。
    if (field === 'reasoningEffort') {
      return setReasoningEffort(value as ReasoningEffort);
    }
    // 权限档位落在默认智能体记录上，不走全局配置接线。
    if (field === 'permissionMode') {
      return setPermissionMode(value as AgentPermissionMode);
    }

    const previous = readField(field);
    writeField(field, value);
    savingKeys.value = new Set(savingKeys.value).add(field);
    try {
      const result = await UserConfigAPI.updateCurrent(payload);
      if (!isOk(result.code)) throw new Error(t('config.saveFailed'));
      // 目录类字段的真值由后端裁剪/归一（搬迁后的生效路径、待重启标记），必须回读一次。
      if (reloadAfterSave.has(field)) {
        await load(true);
      }
      notifySettingsChanged();
      return true;
    } catch (error) {
      console.error(`保存全局配置失败(${field}):`, error);
      writeField(field, previous);
      return false;
    } finally {
      const next = new Set(savingKeys.value);
      next.delete(field);
      savingKeys.value = next;
    }
  };

  /**
   * 一次请求保存重试次数与间隔上限。
   *
   * <p>两者是同一组配置：分两次提交，中途失败会留下「次数已生效、间隔还是旧值」的半套设置，
   * 而用户看到的表单是一起改的。所以这里自己做乐观写入与整体回滚，不走单字段 {@link patch}。</p>
   */
  const saveModelRetry = async (maxRetries: number, maxRetryDelayMs: number): Promise<boolean> => {
    const fields: PatchableField[] = ['modelMaxRetries', 'modelMaxRetryDelayMs'];
    const previous = fields.map(field => readField(field));
    writeField('modelMaxRetries', maxRetries);
    writeField('modelMaxRetryDelayMs', maxRetryDelayMs);
    const keys = new Set(savingKeys.value);
    fields.forEach(field => keys.add(field));
    savingKeys.value = keys;
    try {
      const result = await UserConfigAPI.updateCurrent({
        modelMaxRetries: maxRetries,
        modelMaxRetryDelayMs: maxRetryDelayMs,
      });
      if (!isOk(result.code)) throw new Error(t('config.saveFailed'));
      notifySettingsChanged();
      return true;
    } catch (error) {
      console.error('保存模型重试配置失败:', error);
      writeField('modelMaxRetries', previous[0]);
      writeField('modelMaxRetryDelayMs', previous[1]);
      return false;
    } finally {
      const next = new Set(savingKeys.value);
      fields.forEach(field => next.delete(field));
      savingKeys.value = next;
    }
  };

  /**
   * 浏览器与自动化设置的串行队列。
   *
   * <p>该页所有开关与分段按钮不再共用整体 disabled（避免点一项时把同页其它开关一起置灰闪烁），
   * 改为排队串行提交，每次失败只回滚本次 patch 涉及的字段。</p>
   */
  let browserSettingsChain: Promise<boolean> = Promise.resolve(true);

  /**
   * 局部更新浏览器与自动化设置：乐观更新本地并同步到桌面宿主内存态，落库后端 settings.json，失败仅回滚本次改动的字段。
   */
  const patchBrowserSettings = (patchPayload: BrowserSettingsPatch): Promise<boolean> => {
    const run = async (): Promise<boolean> => {
      const previous: BrowserSettings = {
        ...browserSettings.value,
        blockedDomains: [...browserSettings.value.blockedDomains],
      };
      const optimistic = normalizeBrowserSettings({...previous, ...patchPayload});
      browserSettings.value = optimistic;
      syncBrowserSettings(optimistic);
      savingKeys.value = new Set(savingKeys.value).add('browserSettings');
      try {
        const result = await UserConfigAPI.updateCurrent({browserSettings: patchPayload});
        if (!isOk(result.code)) throw new Error(t('config.saveFailed'));
        notifySettingsChanged();
        return true;
      } catch (error) {
        console.error('保存浏览器设置失败:', error);
        const restored = normalizeBrowserSettings(
          rollbackPatchedFields(browserSettings.value, previous, patchPayload),
        );
        browserSettings.value = restored;
        syncBrowserSettings(restored);
        return false;
      } finally {
        const next = new Set(savingKeys.value);
        next.delete('browserSettings');
        savingKeys.value = next;
      }
    };
    const chained = browserSettingsChain.then(run, run);
    browserSettingsChain = chained.then(() => true, () => true);
    return chained;
  };

  /**
   * 用量统计偏好的串行队列。
   *
   * <p>「改完阈值直接点开关」会连发两次写入：并发提交谁先到后端不定，失败回滚也会互相覆盖。
   * 排队后每一次写入都是「应用到当前值 → 提交 → 失败只回滚本次字段」的完整单元。</p>
   */
  let profileStatsChain: Promise<boolean> = Promise.resolve(true);

  /**
   * 局部更新用量统计偏好：乐观更新本地并落库，失败只回滚本次改动的字段。
   *
   * @param patch 本次改动的字段（后端按非空字段合并，未传字段保持原值）
   * @returns 是否保存成功
   */
  const patchProfileStats = (patch: Partial<ProfileStatsConfig>): Promise<boolean> => {
    const run = async (): Promise<boolean> => {
      const previous = {...profileStats.value};
      profileStats.value = resolveProfileStats({...profileStats.value, ...patch});
      savingKeys.value = new Set(savingKeys.value).add('profileStats');
      try {
        const result = await UserConfigAPI.updateCurrent({profileStats: patch});
        if (!isOk(result.code)) throw new Error(t('config.saveFailed'));
        notifySettingsChanged();
        return true;
      } catch (error) {
        console.error('保存用量统计偏好失败:', error);
        profileStats.value = resolveProfileStats(
          rollbackPatchedFields(profileStats.value, previous, patch),
        );
        return false;
      } finally {
        const next = new Set(savingKeys.value);
        next.delete('profileStats');
        savingKeys.value = next;
      }
    };
    const chained = profileStatsChain.then(run, run);
    profileStatsChain = chained.then(() => true, () => true);
    return chained;
  };

  return {
    // 状态
    loaded,
    loadError,
    savingKeys,
    modelId,
    permissionMode,
    reasoningEffort,
    maxTokens,
    planMaxReminders,
    envType,
    renderTheme,
    dataDir,
    skillDir,
    loadGlobalSkills,
    teamSize,
    subAgentMode,
    browserUaSanitization,
    keepAwake,
    hideOnClose,
    browserSettings,
    collectUrls,
    autoMemoryDistill,
    wikiMaxEntries,
    wikiMaxTokens,
    bypassModelId,
    bypassReasoningEffort,
    bypassCompaction,
    bypassPrediction,
    bypassSessionNaming,
    imageModelId,
    imageGenerationMaxCalls,
    speechModelId,
    speechMode,
    localSpeechModelId,
    transcriptionModelId,
    transcriptionMode,
    localTranscriptionModelId,
    transcriptionLanguage,
    streamChat,
    modelMaxRetries,
    modelMaxRetryDelayMs,
    pluginPrefsJson,
    profileStats,
    dataDirRestartRequired,
    fontScale,
    contextWindow,
    contextWindowTokens,
    // 派生
    reasoningEffortPending,
    fontScalePending,
    keepAwakePending,
    hideOnClosePending,
    contextWindowPending,
    // 行为
    load,
    applyConfig,
    reconcile,
    patch,
    patchBrowserSettings,
    patchProfileStats,
    saveCollectUrls,
    saveModelRetry,
    setReasoningEffort,
  };
});
