package com.summit.lx.user_configs.domain.model;


import com.summit.core.conf.ReasoningEffortPlan;
import com.summit.core.conf.ReasoningEffortPreset;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.local.LocalInstance;
import com.summit.lx.shared.model.ContextWindowPreset;
import com.summit.lx.shared.model.TranscriptionMode;
import com.summit.lx.shared.model.WorkspaceType;
import lombok.Builder;
import lombok.Getter;
import lombok.NonNull;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 通用配置领域模型：本地实例的默认环境（工作区类型、未完成任务提醒上限等）。
 */
@Getter
@Builder
public class UserConfig {
    public static final int DEFAULT_IMAGE_GENERATION_MAX_CALLS = 10;
    public static final int MAX_IMAGE_GENERATION_CALLS = 20;


    public record WorkSpaceConfig(WorkspaceType type) {
    }

    public enum RenderTheme {
        LIGHT,
        DARK;
    }

    /**
     * 界面全局字号档位，与前端 4 档一一对应。
     */
    public enum FontScale {
        SMALL,
        MEDIUM,
        LARGE,
        X_LARGE;

        /** 空值/空串返回 null（未设置）；非空值按 name 解析。 */
        public static FontScale fromString(String value) {
            if (value == null || value.isBlank()) return null;
            return FontScale.valueOf(value.trim().toUpperCase());
        }

        /** 白名单判定：先判合法再 valueOf，报错文案才能带上可选值。 */
        public static boolean isSupported(String normalized) {
            for (FontScale scale : FontScale.values()) {
                if (scale.name().equals(normalized)) return true;
            }
            return false;
        }
    }

    public static final int DEFAULT_PLAN_MAX_REMINDERS = 10;
    /** 未设置时的字号档位：与历史界面观感（默认字号）一致，避免老库升级后视觉跳变。 */
    public static final FontScale DEFAULT_FONT_SCALE = FontScale.MEDIUM;
    /** 未设置时的上下文窗口档位：256K，与框架默认窗口同口径。 */
    public static final ContextWindowPreset DEFAULT_CONTEXT_WINDOW = ContextWindowPreset.K256;
    public static final int DEFAULT_MAX_TOKENS = 102400;
    /** 未设置时的流式开关：默认流式，与历史行为一致，升级不改变现有观感。 */
    public static final boolean DEFAULT_STREAM_CHAT = true;
    /** 未设置时的通用子代理委派开关：默认关闭，升级后工具清单与提示词逐字不变。 */
    public static final boolean DEFAULT_SUB_AGENT_MODE = false;
    /** 未设置时的内嵌浏览器 UA 清洗开关：默认关闭（保留原生默认 UA）。 */
    public static final boolean DEFAULT_BROWSER_UA_SANITIZATION = false;
    /** 未设置时的「防止计算机休眠」开关：默认关闭，不改变既有电源行为。 */
    public static final boolean DEFAULT_KEEP_AWAKE = false;
    /** 未设置时的「关闭窗口时隐藏到托盘」开关：默认开启，与历史关闭行为一致。 */
    public static final boolean DEFAULT_HIDE_ON_CLOSE = true;
    /** 未设置时的执行后自动沉淀记忆开关：默认关闭，避免未配专用压缩模型时静默发起旁路请求。 */
    public static final boolean DEFAULT_AUTO_MEMORY_DISTILL = false;
    /** 未设置时的「自动加载全局技能清单」开关：默认开启，与引入该开关前的行为一致。 */
    public static final boolean DEFAULT_LOAD_GLOBAL_SKILLS = true;
    /** 未设置时的旁路功能开关：默认关闭，与「配好了才生效」的既有观感一致。 */
    public static final boolean DEFAULT_BYPASS_SWITCH = false;
    /** 未设置时的重试次数：与框架 RetryConfig 缺省一致，升级不改变现有重试行为。 */
    public static final int DEFAULT_MODEL_RETRIES = 3;
    /** 单次模型调用的重放上限：再多就是对着一条注定失败的请求反复烧钱。 */
    public static final int MAX_MODEL_RETRIES = 10;
    /** 未设置时的重试间隔上限：与框架 RetryConfig 的 maxDelay 缺省一致。 */
    public static final int DEFAULT_MODEL_RETRY_DELAY_MS = 10_000;
    /** 间隔下限：低于 100ms 的重放等于没有等待，对限流毫无意义。 */
    public static final int MIN_MODEL_RETRY_DELAY_MS = 100;
    /** 间隔上限：框架 RetryUtil 的绝对上限就是 60 秒，存更大只会被静默截断。 */
    public static final int MAX_MODEL_RETRY_DELAY_MS = 60_000;
    /** 目录类字段的最大长度，与 user_configs.data_dir / skill_dir 的列宽一致。 */
    public static final int MAX_DIRECTORY_LENGTH = 500;
    /** 工作树根目录缺省值：与 settings.json 同根的 ~/.lingxi/worktrees（yaml 的 lingxi.git.worktree.dir 同口径）。 */
    public static final String DEFAULT_GIT_WORKTREE_PATH =
            Path.of(System.getProperty("user.home"), ".lingxi", "worktrees").toString();
    /** 团队规模上限的合法区间：0 人团队没有意义，无上限则等于没设防。 */
    public static final int MIN_TEAM_SIZE = 1;
    public static final int MAX_TEAM_SIZE = 50;
    /** 项目 wiki 篇数上限的合法区间：低于 1 等于关掉目录，过高则提示词里的目录预算失控。 */
    public static final int MIN_WIKI_MAX_ENTRIES = 1;
    public static final int MAX_WIKI_MAX_ENTRIES = 200;
    /** 单篇 wiki 高水位 token 的合法区间：低于 200 装不下一段模块知识，过高则分段读取成本失控。 */
    public static final int MIN_WIKI_MAX_TOKENS = 200;
    public static final int MAX_WIKI_MAX_TOKENS = 100_000;
    /** 本地语音模型 ID 最大长度与字符白名单，防止路径穿越或非法文件名。 */
    private static final int MAX_LOCAL_MODEL_ID_LENGTH = 100;
    private static final Pattern LOCAL_MODEL_ID_PATTERN = Pattern.compile("^[a-zA-Z0-9._-]+$");
    /** 语音识别语言代码白名单（BCP-47 简码，如 zh/en/ja/yue/pt-br）。 */
    private static final Pattern TRANSCRIPTION_LANGUAGE_PATTERN = Pattern.compile("^[a-z]{2,8}(-[a-z0-9]{2,8})?$");

    private final Long id;

    private WorkSpaceConfig workSpaceConfig;
    private Integer planMaxReminders;
    /**
     * 当前用户选中的模型（关联 model_config.id；空表示未选择）
     */
    private Long modelId;
    /**
     * 模型最大 Token 数；空表示沿用模型/框架缺省。
     */
    private Integer maxTokens;
    /**
     * 思考强度：命中框架预设即预设强度，其余是自定义强度；空表示沿用框架缺省。
     */
    private String reasoningEffort;
    /**
     * 前端界面主题
     */
    private RenderTheme renderTheme;
    /**
     * 界面全局字号档位；空值表示未设置，读取时归一到 {@link #DEFAULT_FONT_SCALE}。
     */
    private FontScale fontScale;

    /**
     * 应用运行期间是否阻止系统休眠（对应 settings.json 的 {@code desktop.keepAwake}）。
     *
     * <p>空值表示未设置，读取时归一到 {@link #DEFAULT_KEEP_AWAKE}（关闭）。
     * 本机 Tauri 宿主据此决定是否持续声明「系统与屏幕需要保持可用」。</p>
     */
    private Boolean keepAwake;

    /**
     * 关闭主窗口时是否隐藏到托盘（对应 settings.json 的 {@code desktop.hideOnClose}）。
     *
     * <p>空值表示未设置，读取时归一到 {@link #DEFAULT_HIDE_ON_CLOSE}（隐藏到托盘，与原行为一致）。
     * 关闭后点击关闭按钮直接退出应用。</p>
     */
    private Boolean hideOnClose;

    /**
     * 单次模型请求的上下文窗口档位；空值表示未设置，读取时归一到 {@link #DEFAULT_CONTEXT_WINDOW}。
     *
     * <p>它随每次请求下发为框架的 {@code ContextSpec.contextWindow.inputTokens}；修改档位落库后会发布
     * {@code ContextWindowChangedEvent}，正在运行的执行也会同步刷新内存窗口并在下一个边界检查点生效。</p>
     */
    private ContextWindowPreset contextWindow;

    /**
     * 会话数据存放目录
     */
    private String dataDir;
    /**
     * skills存放目录
     */
    private String skillDir;

    /**
     * 是否把全局技能清单（{@code ~/.agents/skills}）一并当技能根。
     *
     * <p>空值表示未设置，读取时归一到 {@link #DEFAULT_LOAD_GLOBAL_SKILLS}（开启）。关掉后第三方工具装的
     * 技能不进清单也不进上下文，用户自己的技能目录与随包内置技能照常工作。</p>
     */
    private Boolean loadGlobalSkills;

    /**
     * 文本旁路模型（关联 model_config.id）：上下文压缩、指令预测、会话命名、记忆沉淀共用同一个。
     *
     * <p>空值表示未配置 —— 所有旁路功能一律静默跳过，不回落对话模型。生图模型不在此列：
     * 图片能力与文本模型互斥，它仍是独立的能力选择（{@link #imageModelId}）。</p>
     */
    private Long bypassModelId;
    /**
     * 旁路调用的思考强度：空值表示沿用全局 {@link #reasoningEffort}。
     *
     * <p>旁路是用户另配的一条独立模型，档位不该被对话链路绑死：拿对话的「最高思考」去跑
     * 几十 token 的旁路请求，预算会整段耗在思考上。</p>
     */
    private String bypassReasoningEffort;
    /** 旁路开关：上下文压缩；空值表示未设置，读取时归一到 {@link #DEFAULT_BYPASS_SWITCH}。 */
    private Boolean bypassCompaction;
    /** 旁路开关：指令预测；空值表示未设置，读取时归一到 {@link #DEFAULT_BYPASS_SWITCH}。 */
    private Boolean bypassPrediction;
    /** 旁路开关：会话命名；空值表示未设置，读取时归一到 {@link #DEFAULT_BYPASS_SWITCH}。 */
    private Boolean bypassSessionNaming;
    /** 生图模型（关联 model_config.id）：独立的能力选择，不并入文本旁路。 */
    private Long imageModelId;
    /** 每次执行的生图工具调用上限，失败调用也占用次数。 */
    private Integer imageGenerationMaxCalls;
    /** 语音合成模型（关联 model_config.id）：朗读一轮回复的正文，空表示不朗读。 */
    private Long speechModelId;
    /** 语音朗读模式：CLOUD / LOCAL；空值表示未设置，读取时归一为 {@link TranscriptionMode#DEFAULT}。 */
    private TranscriptionMode speechMode;
    /** 本地语音朗读模型 ID；空值表示未选中。 */
    private String localSpeechModelId;
    /** 语音识别模型（关联 model_config.id）：把录音转成输入框文本，空表示不支持语音输入。 */
    private Long transcriptionModelId;
    /** 语音识别模式：CLOUD / LOCAL；空值表示未设置，读取时归一为 {@link TranscriptionMode#DEFAULT}。 */
    private TranscriptionMode transcriptionMode;
    /** 本地语音识别模型 ID；空值表示未选中。 */
    private String localTranscriptionModelId;
    /** 语音识别语言代码；空值表示自动检测。 */
    private String transcriptionLanguage;

    /**
     * 最大团队规模
     */
    private Integer teamSize;

    /**
     * 普通模型请求是否流式输出（SSE 逐字返回）。
     *
     * <p>空值表示未设置，读取时归一到 {@link #DEFAULT_STREAM_CHAT}（流式）。流式是连接级属性：
     * 它决定主对话/子 Agent 的对话请求走 streaming 还是同步 invoker，与「思考内容是否回传」
     * （框架的 returnThinking/sendThinking）是两回事，这里只控制前者。</p>
     */
    private Boolean streamChat;

    /**
     * 非团队会话是否允许委派子代理。
     *
     * <p>空值表示未设置，读取时归一到 {@link #DEFAULT_SUB_AGENT_MODE}（关闭）。它与团队绑定正交：
     * 团队会话按团队名单委派，不受本开关影响；本开关只决定「没有团队时能不能委派」，
     * 可委派目标限定在 {@code agent.delegatable} 为真的通用池内。</p>
     */
    private Boolean subAgentMode;

    /**
     * 内嵌浏览器是否开启 UA 清洗。
     *
     * <p>空值表示未设置，读取时归一到 {@link #DEFAULT_BROWSER_UA_SANITIZATION}（关闭）。
     * 开启后清洗为标准桌面 Chrome UA；关闭时保留宿主默认 UA。</p>
     */
    private Boolean browserUaSanitization;

    /** 内嵌浏览器与自动化完整偏好（对应 settings.json 的 browser 分组）。 */
    private BrowserSettings browserSettings;
    /** 用量统计偏好（对应 settings.json 的 profileStats 分组）；空表示全部取默认。 */
    private ProfileStats profileStats;

    /**
     * 网址收藏列表（对应 settings.json 的 {@code browser.collectUrls}）：右侧栏网页面板的书签。
     *
     * <p>空值表示尚未收藏任何网址；读取时归一到空列表，写入时整表覆盖。</p>
     */
    private List<CollectUrl> collectUrls;

    /**
     * 执行收口后是否旁路自动沉淀记忆。
     *
     * <p>空值表示未设置，读取时归一到 {@link #DEFAULT_AUTO_MEMORY_DISTILL}（关闭）。</p>
     */
    private Boolean autoMemoryDistill;

    /**
     * 一次模型调用失败后的最大重放次数；空值表示未设置，读取时归一到 {@link #DEFAULT_MODEL_RETRIES}。
     *
     * <p>0 等价于「不重试」：不再单独存一个开关，避免「开关关了、次数还留着一个数」的两套真源。</p>
     */
    private Integer modelMaxRetries;
    /**
     * 相邻两次重放的最长等待间隔（毫秒）；空值表示未设置，读取时归一到
     * {@link #DEFAULT_MODEL_RETRY_DELAY_MS}。它只是退避上限，实际等待由框架在 0~上限之间抖动。
     */
    private Integer modelMaxRetryDelayMs;

    /** 插件启停与 single 槽位仲裁偏好 JSON。 */
    private String pluginPrefsJson;

    /**
     * Git 工作树根目录（对应 settings.json 的 {@code git.worktreePath}）。
     *
     * <p>空值表示未设置，读取时归一到 {@link #DEFAULT_GIT_WORKTREE_PATH}。新工作树落在
     * {@code <该目录>/<仓库目录名>/lx_<仓库目录名>_HHmm}。</p>
     */
    private String gitWorktreePath;

    /**
     * 项目 wiki 目录篇数上限：系统提示词里最多列出多少篇、超过多少篇才提示合并。
     *
     * <p>空值表示未设置，由配置项 {@code lingxi.memory.wiki.max-entries} 兜底 ——
     * 与 {@code skillDir}/{@code teamSize} 同一套「yaml 只作缺省、设置行才是真源」口径。</p>
     */
    private Integer wikiMaxEntries;

    /**
     * 单篇项目 wiki 的高水位 token 上限：超出后写入回执会提醒精简或拆分（只提醒，不阻断写入）。
     *
     * <p>空值表示未设置，由配置项 {@code lingxi.memory.wiki.max-tokens} 兜底。</p>
     */
    private Integer wikiMaxTokens;


    private Integer status;

    private final Instant createAt;

    private Instant updateAt;


    /**
     * 单例默认配置。主键固定为 {@code LocalInstance.SETTINGS_ROW_ID}：
     * 表列非自增且有 {@code CHECK (id = 1)} 约束，落行必须显式带主键，
     * 否则 INSERT 直接失败 —— 从结构上杜绝「自增落行 ≠ 1 导致永远读不到」的缺陷。
     */
    public static UserConfig defaultConfig() {
        return UserConfig.builder()
                .id(LocalInstance.SETTINGS_ROW_ID)
                .planMaxReminders(DEFAULT_PLAN_MAX_REMINDERS)
                .reasoningEffort(ReasoningEffortPreset.LOW.value())
                .maxTokens(DEFAULT_MAX_TOKENS)
                .streamChat(DEFAULT_STREAM_CHAT)
                .modelMaxRetries(DEFAULT_MODEL_RETRIES)
                .modelMaxRetryDelayMs(DEFAULT_MODEL_RETRY_DELAY_MS)
                .createAt(Instant.now())
                .updateAt(Instant.now())
                .workSpaceConfig(new WorkSpaceConfig(WorkspaceType.hostDefault()))
                .build();
    }

    public void delete() {
        this.status = 0;
        update();
    }
    public void changeRenderTheme(String s) {
        this.renderTheme = RenderTheme.valueOf(s.toUpperCase());
        update();
    }

    /**
     * 切换界面字号档位；入参为空表示「回到未设置」（读取时取 {@link #DEFAULT_FONT_SCALE}）。
     *
     * <p>非法档位直接抛业务异常而不是静默回落 MEDIUM：回落会让调用方拿到「成功」却看到别的档位，
     * 契约违约被藏起来，排查时无从下手。</p>
     */
    public void changeFontScale(String fontScale) {
        this.fontScale = parseFontScale(fontScale);
        update();
    }

    /** 归一校验：null/空串 = 未设置；其余必须落在 SMALL/MEDIUM/LARGE/X_LARGE 白名单内。 */
    private FontScale parseFontScale(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toUpperCase();
        throwIf(!FontScale.isSupported(normalized), "字体大小档位不支持: " + raw + "，可选 SMALL/MEDIUM/LARGE/X_LARGE");
        return FontScale.valueOf(normalized);
    }

    /** 读取侧归一：未设置按默认档位输出，前端不需要各自猜默认值。 */
    public FontScale resolveFontScale() {
        return this.fontScale == null ? DEFAULT_FONT_SCALE : this.fontScale;
    }

    /**
     * 切换上下文窗口档位；null/空串表示「回到未设置」（读取时取 {@link #DEFAULT_CONTEXT_WINDOW}）。
     *
     * <p>非法档位直接抛业务异常而不是静默回落 256K：回落会让调用方拿到「成功」却看到别的档位，
     * 契约违约被藏起来，排查时无从下手。</p>
     */
    public void changeContextWindow(String contextWindow) {
        if (contextWindow == null || contextWindow.isBlank()) {
            this.contextWindow = null;
            update();
            return;
        }
        ContextWindowPreset preset = ContextWindowPreset.fromValue(contextWindow.trim().toLowerCase());
        throwIf(preset == null, "上下文窗口档位不支持: " + contextWindow + "，可选 256k/300k/512k/1m");
        this.contextWindow = preset;
        update();
    }

    /** 读取侧归一：未设置按 256K 输出，前端与请求装配都不必各自猜缺省。 */
    public ContextWindowPreset resolveContextWindow() {
        return this.contextWindow == null ? DEFAULT_CONTEXT_WINDOW : this.contextWindow;
    }

    public void changePlanMaxReminders(@NonNull Integer planMaxReminders) {
        if (planMaxReminders < 0) return;
        this.planMaxReminders = planMaxReminders;
        update();
    }

    public void changeWorkspace(@NonNull WorkSpaceConfig workSpaceConfig) {
        if (workSpaceConfig.type == null) return;
        this.workSpaceConfig = workSpaceConfig;
        update();
    }

    public void changeModel(@NonNull Long modelId) {
        this.modelId = modelId;
        update();
    }

    /**
     * 切换旁路模型；{@code bypassModelId} 允许为空，表示「关闭全部旁路调用」。
     */
    public void changeBypassModel(Long bypassModelId) {
        this.bypassModelId = bypassModelId;
        update();
    }

    /**
     * 切换单个旁路功能的开关；{@code null} 表示回到默认（关闭），由读取侧归一。
     *
     * <p>记忆沉淀复用历史字段 {@code autoMemoryDistill}：它本来就是这个语义，
     * 再开一列只会出现「两个开关谁说了算」的第二真源。</p>
     */
    public void changeBypassFeature(BypassFeature feature, Boolean enabled) {
        if (feature == null) {
            return;
        }
        switch (feature) {
            case COMPACTION -> this.bypassCompaction = enabled;
            case PREDICTION -> this.bypassPrediction = enabled;
            case SESSION_NAMING -> this.bypassSessionNaming = enabled;
            case MEMORY_DISTILL -> this.autoMemoryDistill = enabled;
        }
        update();
    }

    /** 读取侧归一：单个旁路功能的开关状态，未设置按 {@link #DEFAULT_BYPASS_SWITCH} 输出。 */
    public boolean resolveBypassEnabled(BypassFeature feature) {
        Boolean raw = switch (feature) {
            case COMPACTION -> this.bypassCompaction;
            case PREDICTION -> this.bypassPrediction;
            case SESSION_NAMING -> this.bypassSessionNaming;
            case MEMORY_DISTILL -> this.autoMemoryDistill;
        };
        if (raw != null) {
            return raw;
        }
        return feature == BypassFeature.MEMORY_DISTILL ? DEFAULT_AUTO_MEMORY_DISTILL : DEFAULT_BYPASS_SWITCH;
    }

    public void changeImageModel(Long imageModelId) {
        this.imageModelId = imageModelId;
        update();
    }

    /** 切换朗读（合成）模型；空值表示不朗读。 */
    public void changeSpeechModel(Long speechModelId) {
        this.speechModelId = speechModelId;
        update();
    }

    /** 切换语音朗读模式；空值回到默认（CLOUD），不清空已配置的云端 {@link #speechModelId}。 */
    public void changeSpeechMode(String rawMode) {
        this.speechMode = TranscriptionMode.parseStrict(rawMode);
        update();
    }

    /** 读取侧归一：未设置时按 {@link TranscriptionMode#DEFAULT} 输出。 */
    public TranscriptionMode resolveSpeechMode() {
        return this.speechMode == null ? TranscriptionMode.DEFAULT : this.speechMode;
    }

    /** 切换本地语音朗读模型；空值表示取消选中。 */
    public void changeLocalSpeechModel(String localModelId) {
        this.localSpeechModelId = normalizeLocalModelId(localModelId);
        update();
    }

    /** 切换语音输入（识别）模型；空值表示不支持语音输入。 */
    public void changeTranscriptionModel(Long transcriptionModelId) {
        this.transcriptionModelId = transcriptionModelId;
        update();
    }

    /** 切换语音识别模式；空值回到默认（CLOUD），不清空已配置的云端 {@link #transcriptionModelId}。 */
    public void changeTranscriptionMode(String rawMode) {
        this.transcriptionMode = TranscriptionMode.parseStrict(rawMode);
        update();
    }

    /** 读取侧归一：未设置时按 {@link TranscriptionMode#DEFAULT} 输出。 */
    public TranscriptionMode resolveTranscriptionMode() {
        return this.transcriptionMode == null ? TranscriptionMode.DEFAULT : this.transcriptionMode;
    }

    /** 切换本地语音识别模型；空值表示取消选中。 */
    public void changeLocalTranscriptionModel(String localModelId) {
        this.localTranscriptionModelId = normalizeLocalModelId(localModelId);
        update();
    }

    private String normalizeLocalModelId(String localModelId) {
        if (localModelId == null || localModelId.isBlank()) {
            return null;
        }
        String trimmed = localModelId.trim();
        throwIf(trimmed.length() > MAX_LOCAL_MODEL_ID_LENGTH || !LOCAL_MODEL_ID_PATTERN.matcher(trimmed).matches(),
                "本地语音模型标识不合法: " + localModelId);
        return trimmed;
    }

    /** 切换语音识别语言；空值或 {@code auto} 表示自动检测。 */
    public void changeTranscriptionLanguage(String language) {
        if (language == null || language.isBlank() || "auto".equalsIgnoreCase(language.trim())) {
            this.transcriptionLanguage = null;
            update();
            return;
        }
        String normalized = language.trim().toLowerCase(Locale.ROOT);
        throwIf(!TRANSCRIPTION_LANGUAGE_PATTERN.matcher(normalized).matches(),
                "识别语言代码格式不正确: " + language);
        this.transcriptionLanguage = normalized;
        update();
    }

    public void changeImageGenerationMaxCalls(Integer count) {
        throwIf(count == null || count < 0 || count > MAX_IMAGE_GENERATION_CALLS,
                "每次执行的生图次数必须在 0~" + MAX_IMAGE_GENERATION_CALLS + " 之间");
        this.imageGenerationMaxCalls = count;
        update();
    }

    /**
     * 切换普通模型请求的流式输出；{@code null} 表示回到默认（流式），由读取侧归一。
     */
    public void changeStreamChat(Boolean streamChat) {
        this.streamChat = streamChat;
        update();
    }

    /** 读取侧归一：未设置按 {@link #DEFAULT_STREAM_CHAT} 输出，前端与运行时都不必各自猜缺省。 */
    public boolean resolveStreamChat() {
        return this.streamChat == null ? DEFAULT_STREAM_CHAT : this.streamChat;
    }

    /**
     * 切换非团队会话的子代理委派开关；{@code null} 表示回到默认（关闭），由读取侧归一。
     */
    public void changeSubAgentMode(Boolean subAgentMode) {
        this.subAgentMode = subAgentMode;
        update();
    }

    /** 读取侧归一：未设置按 {@link #DEFAULT_SUB_AGENT_MODE} 输出。 */
    public boolean resolveSubAgentMode() {
        return this.subAgentMode == null ? DEFAULT_SUB_AGENT_MODE : this.subAgentMode;
    }

    /** 切换内嵌浏览器 UA 清洗开关；{@code null} 表示回到默认（关闭），由读取侧归一。 */
    public void changeBrowserUaSanitization(Boolean browserUaSanitization) {
        this.browserUaSanitization = browserUaSanitization;
        update();
    }

    /** 读取侧归一：未设置按 {@link #DEFAULT_BROWSER_UA_SANITIZATION} 输出。 */
    public boolean resolveBrowserUaSanitization() {
        return this.browserUaSanitization == null ? DEFAULT_BROWSER_UA_SANITIZATION : this.browserUaSanitization;
    }

    /** 切换「防止计算机休眠」开关；{@code null} 表示回到默认（关闭），由读取侧归一。 */
    public void changeKeepAwake(Boolean keepAwake) {
        this.keepAwake = keepAwake;
        update();
    }

    /** 读取侧归一：未设置按 {@link #DEFAULT_KEEP_AWAKE} 输出。 */
    public boolean resolveKeepAwake() {
        return this.keepAwake == null ? DEFAULT_KEEP_AWAKE : this.keepAwake;
    }

    /** 切换「关闭窗口时隐藏到托盘」开关；{@code null} 表示回到默认（开启），由读取侧归一。 */
    public void changeHideOnClose(Boolean hideOnClose) {
        this.hideOnClose = hideOnClose;
        update();
    }

    /** 读取侧归一：未设置按 {@link #DEFAULT_HIDE_ON_CLOSE} 输出。 */
    public boolean resolveHideOnClose() {
        return this.hideOnClose == null ? DEFAULT_HIDE_ON_CLOSE : this.hideOnClose;
    }

    /** 合并更新浏览器与自动化设置（仅非 null 字段生效）；非法代理地址直接拒绝，不静默回落。 */
    public void changeBrowserSettings(BrowserSettings patch) {
        if (patch != null) {
            throwIf(!BrowserSettings.isValidProxyUrl(patch.getProxyUrl()),
                    "代理地址格式不正确：以 http://、https://、socks5:// 或 socks5h:// 开头，例如 socks5://127.0.0.1:7890");
        }
        this.browserSettings = BrowserSettings.mergePatch(this.browserSettings, patch);
        update();
    }

    /** 读取侧归一：未设置字段按默认值补全。 */
    public BrowserSettings resolveBrowserSettings() {
        return BrowserSettings.resolved(this.browserSettings);
    }

    /**
     * 覆盖式更新网址收藏列表：整表替换，非 http/https 地址直接拒绝并指出是哪一条。
     *
     * <p>收藏与取消收藏都由前端算出完整列表提交，这里不做增量合并；去重与标题回退落在
     * {@link CollectUrl#sanitize(List)}。拒绝而不是静默丢弃，是为了让「传了却没收进去」这件事
     * 当场暴露：收藏失败的按钮状态必须和落盘的列表一致。</p>
     */
    public void changeCollectUrls(List<CollectUrl> collectUrls) {
        List<CollectUrl> items = collectUrls == null ? List.of() : collectUrls;
        for (CollectUrl item : items) {
            if (item == null) {
                continue;
            }
            String url = item.getUrl() == null ? "" : item.getUrl().trim();
            if (url.isEmpty()) {
                continue;
            }
            throwIf(!CollectUrl.isSupportedUrl(url), "收藏网址必须是 http/https 地址: " + url);
        }
        this.collectUrls = CollectUrl.sanitize(items);
        update();
    }

    /** 读取侧归一：设置行缺失或手改出的非法条目一律剔除，前端拿到的永远是可打开的干净列表。 */
    public List<CollectUrl> resolveCollectUrls() {
        return CollectUrl.sanitize(this.collectUrls);
    }

    /** 切换执行后自动沉淀记忆开关；{@code null} 表示回到默认（关闭），由读取侧归一。 */
    public void changeAutoMemoryDistill(Boolean autoMemoryDistill) {
        this.autoMemoryDistill = autoMemoryDistill;
        update();
    }

    /** 读取侧归一：未设置按 {@link #DEFAULT_AUTO_MEMORY_DISTILL} 输出。 */
    public boolean resolveAutoMemoryDistill() {
        return this.autoMemoryDistill == null ? DEFAULT_AUTO_MEMORY_DISTILL : this.autoMemoryDistill;
    }

    /**
     * 设置模型调用最大重试次数：越界直接抛业务错，不静默夹紧 ——
     * 夹紧会让用户填的数字和实际生效的数字不一致，出了问题无从对照。
     */
    public void changeModelMaxRetries(@NonNull Integer maxRetries) {
        throwIf(maxRetries < 0 || maxRetries > MAX_MODEL_RETRIES,
                "最大重试次数必须在 0~" + MAX_MODEL_RETRIES + " 之间");
        this.modelMaxRetries = maxRetries;
        update();
    }

    /** 设置重试间隔上限（毫秒）；语义与 {@link #changeModelMaxRetries} 一致，越界即报错。 */
    public void changeModelMaxRetryDelayMs(@NonNull Integer delayMs) {
        throwIf(delayMs < MIN_MODEL_RETRY_DELAY_MS || delayMs > MAX_MODEL_RETRY_DELAY_MS,
                "最大重试间隔必须在 " + MIN_MODEL_RETRY_DELAY_MS + "~" + MAX_MODEL_RETRY_DELAY_MS + " 毫秒之间");
        this.modelMaxRetryDelayMs = delayMs;
        update();
    }

    /** 读取侧归一：未设置按框架缺省的重试次数输出。 */
    public int resolveModelMaxRetries() {
        return this.modelMaxRetries == null ? DEFAULT_MODEL_RETRIES : this.modelMaxRetries;
    }

    /** 读取侧归一：未设置按框架缺省的重试间隔输出。 */
    public int resolveModelMaxRetryDelayMs() {
        return this.modelMaxRetryDelayMs == null ? DEFAULT_MODEL_RETRY_DELAY_MS : this.modelMaxRetryDelayMs;
    }

    /** 更新插件启停与 single 槽位仲裁偏好 JSON。 */
    public void changePluginPrefsJson(String pluginPrefsJson) {
        this.pluginPrefsJson = pluginPrefsJson;
        update();
    }

    /**
     * 切换 Git 工作树根目录；{@code null} 或空串表示回到缺省。
     *
     * <p>相对路径直接拒绝：它会相对后端进程自己的工作目录解析，落点将不可预期。</p>
     */
    public void changeGitWorktreePath(String worktreePath) {
        if (worktreePath == null || worktreePath.isBlank()) {
            this.gitWorktreePath = null;
            update();
            return;
        }
        String trimmed = requireDirectory(worktreePath);
        throwIf(!Path.of(trimmed).isAbsolute(), "工作树目录必须是绝对路径: " + worktreePath);
        this.gitWorktreePath = trimmed;
        update();
    }

    public int resolveImageGenerationMaxCalls() {
        return imageGenerationMaxCalls == null ? DEFAULT_IMAGE_GENERATION_MAX_CALLS : imageGenerationMaxCalls;
    }

    public void changeMaxTokens(Integer maxTokens) {
        if (maxTokens < 0) return;
        this.maxTokens = maxTokens;
        update();
    }

    /** 思考强度：命中框架预设即预设强度，其余是自定义强度；形态不合法当场拒。 */
    public void changeReasoningEffort(String reasoningEffort) {
        requireValidReasoningEffort(reasoningEffort);
        this.reasoningEffort = reasoningEffort;
        update();
    }

    /** 切换旁路调用的思考强度；{@code null} 表示回到「沿用全局思考强度」。 */
    public void changeBypassReasoningEffort(String bypassReasoningEffort) {
        requireValidReasoningEffort(bypassReasoningEffort);
        this.bypassReasoningEffort = bypassReasoningEffort;
        update();
    }

    /** 思考强度形态的唯一校验点：全局档位与旁路档位共用同一判据，不各写一份白名单。 */
    private void requireValidReasoningEffort(String reasoningEffort) {
        throwIf(reasoningEffort != null && ReasoningEffortPlan.invalidValueReason(reasoningEffort) != null,
                "思考强度取值不合法：须为不含空白与控制字符的单个词，长度不超过 "
                        + ReasoningEffortPlan.MAX_STRENGTH_LENGTH + "，收到 " + reasoningEffort);
    }

    /** 数据存储目录；落库前必须先把库文件搬到该目录，这里只负责「记住新位置」。 */
    public void changeDataDir(@NonNull String dataDir) {
        this.dataDir = requireDirectory(dataDir);
        update();
    }

    /** 技能根目录；与 {@link #changeDataDir} 同理，先搬内容再落库。 */
    public void changeSkillDir(@NonNull String skillDir) {
        this.skillDir = requireDirectory(skillDir);
        update();
    }

    /** 切换自动加载全局技能清单开关；{@code null} 表示回到默认（开启），由读取侧归一。 */
    public void changeLoadGlobalSkills(Boolean loadGlobalSkills) {
        this.loadGlobalSkills = loadGlobalSkills;
        update();
    }

    /** 读取侧归一：未设置按 {@link #DEFAULT_LOAD_GLOBAL_SKILLS} 输出。 */
    public boolean resolveLoadGlobalSkills() {
        return this.loadGlobalSkills == null ? DEFAULT_LOAD_GLOBAL_SKILLS : this.loadGlobalSkills;
    }

    public void changeTeamSize(@NonNull Integer teamSize) {
        if (teamSize < MIN_TEAM_SIZE || teamSize > MAX_TEAM_SIZE) {
            throw new IllegalArgumentException("团队规模上限必须在 " + MIN_TEAM_SIZE + "~" + MAX_TEAM_SIZE + " 之间");
        }
        this.teamSize = teamSize;
        update();
    }

    /** 项目 wiki 篇数上限：区间校验在领域侧收口，前端与接口层不再各写一份。 */
    public void changeWikiMaxEntries(@NonNull Integer wikiMaxEntries) {
        if (wikiMaxEntries < MIN_WIKI_MAX_ENTRIES || wikiMaxEntries > MAX_WIKI_MAX_ENTRIES) {
            throw new IllegalArgumentException(
                    "wiki 篇数上限必须在 " + MIN_WIKI_MAX_ENTRIES + "~" + MAX_WIKI_MAX_ENTRIES + " 之间");
        }
        this.wikiMaxEntries = wikiMaxEntries;
        update();
    }

    /** 单篇 wiki 高水位 token 上限：同上，区间校验只在这里判一次。 */
    public void changeWikiMaxTokens(@NonNull Integer wikiMaxTokens) {
        if (wikiMaxTokens < MIN_WIKI_MAX_TOKENS || wikiMaxTokens > MAX_WIKI_MAX_TOKENS) {
            throw new IllegalArgumentException(
                    "单篇 wiki token 上限必须在 " + MIN_WIKI_MAX_TOKENS + "~" + MAX_WIKI_MAX_TOKENS + " 之间");
        }
        this.wikiMaxTokens = wikiMaxTokens;
        update();
    }

    /** 目录字段统一校验：trim 后非空且不超列宽，避免落库时才被数据库截断。 */
    private static String requireDirectory(String directory) {
        String trimmed = directory == null ? null : directory.trim();
        if (trimmed == null || trimmed.isEmpty()) {
            throw new IllegalArgumentException("目录不能为空");
        }
        if (trimmed.length() > MAX_DIRECTORY_LENGTH) {
            throw new IllegalArgumentException("目录长度不能超过 " + MAX_DIRECTORY_LENGTH);
        }
        return trimmed;
    }


    /**
     * 局部更新用量统计偏好：仅非 null 字段生效，非法取值由 {@link ProfileStats#mergePatch} 直接拒绝。
     */
    public void changeProfileStats(ProfileStats patch) {
        this.profileStats = ProfileStats.mergePatch(this.profileStats, patch);
        update();
    }

    /** 读取侧归一：未设置的字段按默认值补全，前端与统计口径都不必各自猜缺省。 */
    public ProfileStats resolveProfileStats() {
        return ProfileStats.resolved(this.profileStats);
    }

    private void update() {
        this.updateAt = Instant.now();
    }

    /** 业务校验统一入口：报错交给 ClientException，前端能直接展示文案。 */
    private void throwIf(boolean condition, String err) {
        if (condition) {
            throw new ClientException(err);
        }
    }


}
