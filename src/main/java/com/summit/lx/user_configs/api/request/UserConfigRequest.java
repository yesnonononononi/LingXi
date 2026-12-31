package com.summit.lx.user_configs.api.request;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.summit.lx.user_configs.domain.model.BrowserSettings;
import com.summit.lx.user_configs.domain.model.CollectUrl;
import com.summit.lx.user_configs.domain.model.ProfileStats;
import lombok.Data;

import java.util.List;

/** UserConfig 接口层入参（生成骨架） */
@Data
public class UserConfigRequest {
    private Long id;
    private String type;
    private Integer planMaxReminders;
    /** 当前用户选中的模型ID（关联 model_config.id） */
    private Long modelId;

    /** 模型最大 Token 数（空值表示沿用模型/框架缺省）。 */
    private Integer maxTokens;
    /** 思考深度/推理等级（空值表示沿用模型/框架缺省）。 */
    private String reasoningEffort;
    private String renderTheme;
    /** 界面全局字号档位（SMALL/MEDIUM/LARGE/X_LARGE） */
    private String fontScale;

    /**
     * 本次请求是否显式带了 {@code fontScale} 键。
     *
     * <p>与 {@code bypassModelId} 同理：显式传 {@code null} 表示「回到未设置（默认档位）」，
     * 不传表示「保持原值」。两者反序列化后都是 null，只能靠 setter 有没有被调用区分。</p>
     */
    @JsonSetter("fontScale")
    public void markFontScalePresent(String fontScale) {
        this.fontScale = fontScale;
        this.fontScalePresent = true;
    }

    private boolean fontScalePresent;
    /** 数据存储目录；空值表示保持原值（改它会搬运库文件，因此不接受空串「清空」） */
    private String dataDir;
    /** 技能根目录；空值表示保持原值 */
    private String skillDir;
    /** 是否自动加载全局技能清单（~/.agents/skills，空表示保持原值；显式布尔才是设置项） */
    private Boolean loadGlobalSkills;
    /** 团队最大成员数；空值表示沿用配置项缺省 */
    private Integer teamSize;

    /**
     * 本次请求是否显式带了 {@code bypassModelId} 键。
     *
     * <p>与 {@code fontScale} 同理：显式传 {@code null} 表示「取消旁路模型、所有旁路功能停用」，
     * 不传表示「保持原值」。两者反序列化后都是 null，只能靠 setter 有没有被调用区分。</p>
     */
    @JsonSetter("bypassModelId")
    public void markBypassModelIdPresent(Long bypassModelId) {
        this.bypassModelId = bypassModelId;
        this.bypassModelIdPresent = true;
    }

    /** 文本旁路模型ID（关联 model_config.id；空表示未配置，旁路功能一律跳过） */
    private Long bypassModelId;
    private boolean bypassModelIdPresent;

    /** 旁路开关：上下文压缩（空表示保持原值；显式布尔才是设置项） */
    private Boolean bypassCompaction;
    /** 旁路开关：指令预测（空表示保持原值；显式布尔才是设置项） */
    private Boolean bypassPrediction;
    /** 旁路开关：会话命名（空表示保持原值；显式布尔才是设置项） */
    private Boolean bypassSessionNaming;

    /**
     * 旁路调用的思考强度（预设档位或自定义强度）。
     *
     * <p>与 {@code bypassModelId} 同理：显式传 {@code null} 表示「沿用全局思考强度」，
     * 不传表示「保持原值」。两者反序列化后都是 null，只能靠 setter 有没有被调用区分。</p>
     */
    @JsonSetter("bypassReasoningEffort")
    public void markBypassReasoningEffortPresent(String bypassReasoningEffort) {
        this.bypassReasoningEffort = bypassReasoningEffort;
        this.bypassReasoningEffortPresent = true;
    }

    private String bypassReasoningEffort;
    private boolean bypassReasoningEffortPresent;

    private Long imageModelId;
    private boolean imageModelIdPresent;
    private Integer imageGenerationMaxCalls;

    /** 语音合成模型（关联 model_config.id；空表示不朗读） */
    private Long speechModelId;
    private boolean speechModelIdPresent;
    /** 语音朗读模式（CLOUD/LOCAL；显式传 null 回到默认 CLOUD） */
    private String speechMode;
    private boolean speechModePresent;
    /** 本地语音朗读模型 ID（显式传 null 取消选中） */
    private String localSpeechModelId;
    private boolean localSpeechModelIdPresent;
    /** 语音识别模型（关联 model_config.id；空表示不支持语音输入） */
    private Long transcriptionModelId;
    private boolean transcriptionModelIdPresent;
    /** 语音识别模式（CLOUD/LOCAL；显式传 null 回到默认 CLOUD） */
    private String transcriptionMode;
    private boolean transcriptionModePresent;
    /** 本地语音识别模型 ID（显式传 null 取消选中） */
    private String localTranscriptionModelId;
    private boolean localTranscriptionModelIdPresent;
    /** 识别语言代码（显式传 null 或 auto 表示自动检测） */
    private String transcriptionLanguage;
    private boolean transcriptionLanguagePresent;

    /** 普通模型请求是否流式输出（空表示保持原值；显式布尔才是设置项） */
    private Boolean streamChat;
    private boolean streamChatPresent;
    /** 非团队会话是否允许委派子代理（空表示保持原值；显式布尔才是设置项） */
    private Boolean subAgentMode;
    /** 内嵌浏览器是否开启 UA 清洗（空表示保持原值；显式布尔才是设置项） */
    private Boolean browserUaSanitization;
    /** 应用运行期间是否阻止系统休眠（空表示保持原值；显式布尔才是设置项） */
    private Boolean keepAwake;
    /** 关闭主窗口时是否隐藏到托盘（空表示保持原值；显式布尔才是设置项） */
    private Boolean hideOnClose;
    /** 内嵌浏览器与自动化偏好局部补丁（仅非 null 字段生效，空表示保持原值） */
    private BrowserSettings browserSettings;
    /** 网址收藏列表（整表替换；不传保持原值，空数组清空收藏） */
    private List<CollectUrl> collectUrls;
    /** 用量统计偏好局部补丁（仅非 null 字段生效，空表示保持原值） */
    private ProfileStats profileStats;

    /** 执行收口后是否旁路自动沉淀记忆（空表示保持原值；显式布尔才是设置项） */
    private Boolean autoMemoryDistill;
    /** 最大重试次数（0 = 不重试；不传保持原值） */
    private Integer modelMaxRetries;
    /** 最大重试间隔毫秒数（不传保持原值） */
    private Integer modelMaxRetryDelayMs;

    /** 项目 wiki 篇数上限（不传保持原值） */
    private Integer wikiMaxEntries;
    /** 单篇 wiki 高水位 token 上限（不传保持原值） */
    private Integer wikiMaxTokens;

    /** 插件启停与 single 槽位仲裁偏好 JSON（显式带上才改，不带保持原值） */
    private String pluginPrefsJson;
    private boolean pluginPrefsJsonPresent;

    /** Git 工作树根目录（显式 null 或空串回到缺省，不传保持原值） */
    private String gitWorktreePath;
    private boolean gitWorktreePathPresent;

    @JsonSetter("gitWorktreePath")
    public void markGitWorktreePathPresent(String gitWorktreePath) {
        this.gitWorktreePath = gitWorktreePath;
        this.gitWorktreePathPresent = true;
    }

    /** 上下文窗口档位（256k/300k/512k/1m）；不传保持原值，空串回到未设置（默认 256K）。 */
    private String contextWindow;

    /** 显式 null 取消生图模型，未传入则保持原值。 */
    @JsonSetter("imageModelId")
    public void markImageModelIdPresent(Long imageModelId) {
        this.imageModelId = imageModelId;
        this.imageModelIdPresent = true;
    }

    /** 显式 null 取消朗读模型，未传入则保持原值。 */
    @JsonSetter("speechModelId")
    public void markSpeechModelIdPresent(Long speechModelId) {
        this.speechModelId = speechModelId;
        this.speechModelIdPresent = true;
    }

    /** 显式 null 回到默认 CLOUD，未传入则保持原值。 */
    @JsonSetter("speechMode")
    public void markSpeechModePresent(String speechMode) {
        this.speechMode = speechMode;
        this.speechModePresent = true;
    }

    /** 显式 null 取消本地朗读模型，未传入则保持原值。 */
    @JsonSetter("localSpeechModelId")
    public void markLocalSpeechModelIdPresent(String localSpeechModelId) {
        this.localSpeechModelId = localSpeechModelId;
        this.localSpeechModelIdPresent = true;
    }

    /** 显式 null 取消语音输入模型，未传入则保持原值。 */
    @JsonSetter("transcriptionModelId")
    public void markTranscriptionModelIdPresent(Long transcriptionModelId) {
        this.transcriptionModelId = transcriptionModelId;
        this.transcriptionModelIdPresent = true;
    }

    /** 显式 null 回到默认 CLOUD，未传入则保持原值。 */
    @JsonSetter("transcriptionMode")
    public void markTranscriptionModePresent(String transcriptionMode) {
        this.transcriptionMode = transcriptionMode;
        this.transcriptionModePresent = true;
    }

    /** 显式 null 取消本地语音模型，未传入则保持原值。 */
    @JsonSetter("localTranscriptionModelId")
    public void markLocalTranscriptionModelIdPresent(String localTranscriptionModelId) {
        this.localTranscriptionModelId = localTranscriptionModelId;
        this.localTranscriptionModelIdPresent = true;
    }

    /** 显式 null 回到自动检测语言，未传入则保持原值。 */
    @JsonSetter("transcriptionLanguage")
    public void markTranscriptionLanguagePresent(String transcriptionLanguage) {
        this.transcriptionLanguage = transcriptionLanguage;
        this.transcriptionLanguagePresent = true;
    }

    /** 流式开关同 {@code bypassModelId}：显式带上才改，不带保持原值；用 setter 留痕区分「传 null」与「没传」。 */
    @JsonSetter("streamChat")
    public void markStreamChatPresent(Boolean streamChat) {
        this.streamChat = streamChat;
        this.streamChatPresent = true;
    }

    /** 插件偏好 JSON 同 {@code streamChat}：显式带上才改，不带保持原值。 */
    @JsonSetter("pluginPrefsJson")
    public void markPluginPrefsJsonPresent(String pluginPrefsJson) {
        this.pluginPrefsJson = pluginPrefsJson;
        this.pluginPrefsJsonPresent = true;
    }
}
