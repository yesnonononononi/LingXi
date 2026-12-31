package com.summit.lx.user_configs.application.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import com.summit.lx.shared.model.WorkspaceType;
import com.summit.lx.user_configs.domain.model.BrowserSettings;
import com.summit.lx.user_configs.domain.model.CollectUrl;
import com.summit.lx.user_configs.domain.model.ProfileStats;
import lombok.Builder;
import lombok.Data;

import java.util.List;

/** UserConfig 视图对象（生成骨架） */
@Data
@Builder
public class UserConfigVO {
    @JsonSerialize(using = ToStringSerializer.class)
    private final Long id;
    @JsonSerialize(using = ToStringSerializer.class)
    private Long modelId;
    private WorkspaceType type;
    private Integer planMaxReminders;
    /** 模型最大 Token 数；空值表示沿用模型/框架缺省。 */
    private Integer maxTokens;
    /** 思考深度/推理等级：low/none/medium/high/xhigh/max；空值表示沿用模型/框架缺省。 */
    private String reasoningEffort;
    /** 渲染主题：light/dark */
    private String renderTheme;
    /** 界面全局字号档位：SMALL/MEDIUM/LARGE/X_LARGE；未设置时已归一为 MEDIUM。 */
    private String fontScale;
    /** 上下文窗口档位：256k/300k/512k/1m；未设置时已归一为 256k。 */
    private String contextWindow;
    /** 数据存储目录（H2 库文件所在目录）；已是「设置行覆盖配置项」后的生效值，前端只读展示。 */
    private String dataDir;
    /** 技能根目录；同样是生效值。 */
    private String skillDir;
    /** 是否把全局技能清单（~/.agents/skills）一并当技能根；未设置已归一为 true（加载）。 */
    private Boolean loadGlobalSkills;
    /** 团队最大成员数；空值表示沿用配置项缺省。 */
    private Integer teamSize;
    /** 项目 wiki 篇数上限；已是「设置行覆盖配置项」后的生效值。 */
    private Integer wikiMaxEntries;
    /** 单篇 wiki 高水位 token 上限；已是「设置行覆盖配置项」后的生效值。 */
    private Integer wikiMaxTokens;
    /** 文本旁路模型（关联 model_config.id）；空表示未配置，所有旁路功能跳过。 */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long bypassModelId;
    /** 旁路调用的思考强度（预设或自定义强度）；空表示沿用全局思考强度。 */
    private String bypassReasoningEffort;
    /** 旁路开关：上下文压缩；未设置已归一为 false（关闭）。 */
    private Boolean bypassCompaction;
    /** 旁路开关：指令预测；未设置已归一为 false（关闭）。 */
    private Boolean bypassPrediction;
    /** 旁路开关：会话命名；未设置已归一为 false（关闭）。 */
    private Boolean bypassSessionNaming;
    /** 生图模型（关联 model_config.id）；空表示未启用。 */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long imageModelId;
    private Integer imageGenerationMaxCalls;
    /** 语音合成模型（关联 model_config.id）；空表示不朗读。 */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long speechModelId;
    /** 语音朗读模式：CLOUD / LOCAL；未设置已归一为 CLOUD。 */
    private String speechMode;
    /** 本地语音朗读模型 ID；空表示未选中。 */
    private String localSpeechModelId;
    /** 语音识别模型（关联 model_config.id）；空表示不支持语音输入。 */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long transcriptionModelId;
    /** 语音识别模式：CLOUD / LOCAL；未设置已归一为 CLOUD。 */
    private String transcriptionMode;
    /** 本地语音识别模型 ID；空表示未选中。 */
    private String localTranscriptionModelId;
    /** 识别语言代码；空表示自动检测。 */
    private String transcriptionLanguage;
    /** 普通模型请求是否流式输出；未设置已归一为 true（流式）。 */
    private Boolean streamChat;
    /** 非团队会话是否允许委派子代理；未设置已归一为 false（关闭）。 */
    private Boolean subAgentMode;
    /** 内嵌浏览器是否开启 UA 清洗；未设置已归一为 false（关闭）。 */
    private Boolean browserUaSanitization;
    /** 应用运行期间是否阻止系统休眠；未设置已归一为 false（关闭）。 */
    private Boolean keepAwake;
    /** 关闭主窗口时是否隐藏到托盘；未设置已归一为 true（隐藏，与原有关闭行为一致）。 */
    private Boolean hideOnClose;
    /** 内嵌浏览器与自动化完整配置（已按默认值归一）。 */
    private BrowserSettings browserSettings;
    /** 网址收藏列表（右侧栏网页面板的书签）；未设置时已归一为空列表。 */
    private List<CollectUrl> collectUrls;
    /** 用量统计偏好（已按默认值归一）。 */
    private ProfileStats profileStats;

    /** 执行收口后是否旁路自动沉淀记忆；未设置已归一为 false（关闭）。 */
    private Boolean autoMemoryDistill;
    /** 一次模型调用失败后的最大重放次数；未设置已归一为 3，0 表示不重试。 */
    private Integer modelMaxRetries;
    /** 相邻两次重放的最长等待间隔（毫秒）；未设置已归一为 10000。 */
    private Integer modelMaxRetryDelayMs;
    /** 插件启停与 single 槽位仲裁偏好 JSON；空表示尚无已持久化记录。 */
    private String pluginPrefsJson;
    /** Git 工作树根目录（生效值，已按缺省归一）；新工作树落在 {@code <该目录>/<仓库名>/lx_<仓库名>_HHmm}。 */
    private String gitWorktreePath;

    /**
     * 数据目录变更是否待重启生效。
     *
     * <p>库文件在进程启动时打开，改目录只能落库 + 搬运文件，本进程仍写在旧目录上，
     * 必须重启才切得过去。前端据此提示并拦住继续对话 —— 否则这些新数据不在新目录的副本里。</p>
     */
    private Boolean dataDirRestartRequired;
}
