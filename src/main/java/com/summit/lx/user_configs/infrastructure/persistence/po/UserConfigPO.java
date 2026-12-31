package com.summit.lx.user_configs.infrastructure.persistence.po;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.List;

/**
 * {@code settings.json} 的记录类型：单例一行，设置按模块分组嵌套。
 *
 * <p>库里已不再有 {@code user_configs} 表（V44 退休）：本类只承担 JSON 序列化，
 * 主键固定为 {@code LocalInstance.SETTINGS_ROW_ID}，单例约束由仓储的插入校验保证。</p>
 *
 * <p><b>布局</b>：行信封（{@code id}/{@code status}/时间戳）留在顶层，其余按功能模块分组 ——
 * {@code workspace}（运行类型）、{@code model}（对话模型与重试）、
 * {@code bypass}（旁路模型与开关）、{@code media}（生图/语音模型）、{@code team}（团队与子代理委派）、
 * {@code plan}（计划提醒）、{@code memory}（项目 wiki 容量）、{@code ui}（主题与字号）、
 * {@code storage}（数据/技能目录）、{@code plugin}（插件偏好）、{@code git}（工作树落点）。分组口径与设置页分区一致：
 * 新增设置落进已有分组，不再往顶层平铺。未设置的字段不落盘（{@link JsonInclude.Include#NON_NULL}）。</p>
 *
 * <p>{@code ignoreUnknown} 仍然保留：文件里的未知键（含已退场的旧键）一律忽略，
 * 其它字段照常读出，首次回写后这些键自然消失。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public class UserConfigPO {

    /** 单例记录主键恒为 {@code LocalInstance.SETTINGS_ROW_ID}，插入时必须显式赋值。 */
    private Long id;
    private Integer status;
    private Instant createTime;
    private Instant updateTime;

    /** 工作空间运行类型等环境设置。 */
    @JsonSetter(nulls = Nulls.SKIP)
    @Builder.Default
    private Workspace workspace = new Workspace();
    /** 对话模型、推理档位与重放策略。 */
    @JsonSetter(nulls = Nulls.SKIP)
    @Builder.Default
    private Model model = new Model();
    /** 文本旁路模型与各旁路功能开关。 */
    @JsonSetter(nulls = Nulls.SKIP)
    @Builder.Default
    private Bypass bypass = new Bypass();
    /** 生图、语音合成与语音识别模型。 */
    @JsonSetter(nulls = Nulls.SKIP)
    @Builder.Default
    private Media media = new Media();
    /** 团队规模上限与非团队会话的子代理委派开关。 */
    @JsonSetter(nulls = Nulls.SKIP)
    @Builder.Default
    private Team team = new Team();
    /** 计划提醒上限。 */
    @JsonSetter(nulls = Nulls.SKIP)
    @Builder.Default
    private Plan plan = new Plan();
    /** 项目 wiki 的容量上限。 */
    @JsonSetter(nulls = Nulls.SKIP)
    @Builder.Default
    private Memory memory = new Memory();
    /** 界面主题与字号。 */
    @JsonSetter(nulls = Nulls.SKIP)
    @Builder.Default
    private Ui ui = new Ui();
    /** 数据目录与技能目录。 */
    @JsonSetter(nulls = Nulls.SKIP)
    @Builder.Default
    private Storage storage = new Storage();
    /** 插件启停与 single 槽位仲裁偏好。 */
    @JsonSetter(nulls = Nulls.SKIP)
    @Builder.Default
    private Plugin plugin = new Plugin();
    /** Git 偏好：工作树落点。 */
    @JsonSetter(nulls = Nulls.SKIP)
    @Builder.Default
    private Git git = new Git();
    /** 内嵌浏览器与自动化偏好。 */
    @JsonSetter(nulls = Nulls.SKIP)
    @Builder.Default
    private Browser browser = new Browser();
    /** 用量统计偏好（统计口径、热力图展示与单日超限提醒）。 */
    @JsonSetter(nulls = Nulls.SKIP)
    @Builder.Default
    private ProfileStats profileStats = new ProfileStats();
    /** 桌面宿主行为（防止休眠、关闭窗口时隐藏到托盘）。 */
    @JsonSetter(nulls = Nulls.SKIP)
    @Builder.Default
    private Desktop desktop = new Desktop();

    /** 工作空间运行类型等环境设置。 */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class Workspace {
        /** 工作空间运行类型（local/sandbox 等）。 */
        private String type;
    }

    /** 对话模型、推理档位与重放策略。 */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class Model {
        /** 当前用户选中的模型（关联 model_config.id；空表示未选择）。 */
        private Long id;
        /** 模型最大 Token 数（空则由模型/框架缺省兜底）。 */
        private Integer maxTokens;
        /** 思考深度/推理等级（空则由模型/框架缺省兜底）。 */
        private String reasoningEffort;
        /** 单次模型请求的上下文窗口档位（空则由缺省兜底）。 */
        private String contextWindow;
        /** 普通模型请求是否流式输出（空则由缺省兜底）。 */
        private Boolean streamChat;
        /** 调用失败后的重放策略。 */
        @JsonSetter(nulls = Nulls.SKIP)
        @Builder.Default
        private Retry retry = new Retry();

        /** 重放次数与等待间隔。 */
        @Data
        @Builder
        @NoArgsConstructor
        @AllArgsConstructor
        @JsonIgnoreProperties(ignoreUnknown = true)
        @JsonInclude(JsonInclude.Include.NON_NULL)
        public static class Retry {
            /** 一次模型调用失败后的最大重放次数（空则由缺省兜底；0 = 不重试）。 */
            private Integer maxRetries;
            /** 相邻两次重放的最长等待间隔毫秒数（空则由缺省兜底）。 */
            private Integer maxDelayMs;
        }
    }

    /** 文本旁路模型与各旁路功能开关。 */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class Bypass {
        /** 文本旁路模型（关联 model_config.id；空表示未配置，所有旁路功能静默跳过）。 */
        private Long modelId;
        /** 旁路调用的思考强度（空表示沿用全局思考强度）。 */
        private String reasoningEffort;
        /** 旁路开关：上下文压缩。 */
        private Boolean compaction;
        /** 旁路开关：指令预测。 */
        private Boolean prediction;
        /** 旁路开关：会话命名。 */
        private Boolean sessionNaming;
        /** 旁路开关：执行收口后自动沉淀记忆。 */
        private Boolean memoryDistill;
    }

    /** 生图、语音合成与语音识别模型。 */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class Media {
        @JsonSetter(nulls = Nulls.SKIP)
        @Builder.Default
        private Image image = new Image();
        @JsonSetter(nulls = Nulls.SKIP)
        @Builder.Default
        private Speech speech = new Speech();
        @JsonSetter(nulls = Nulls.SKIP)
        @Builder.Default
        private Transcription transcription = new Transcription();

        /** 生图模型与每次执行的调用上限。 */
        @Data
        @Builder
        @NoArgsConstructor
        @AllArgsConstructor
        @JsonIgnoreProperties(ignoreUnknown = true)
        @JsonInclude(JsonInclude.Include.NON_NULL)
        public static class Image {
            /** 生图模型（关联 model_config.id；空表示未启用生图工具）。 */
            private Long modelId;
            /** 每次执行的生图工具调用上限，失败调用也占用次数。 */
            private Integer maxCalls;
        }

        /** 语音合成（朗读）配置。 */
        @Data
        @Builder
        @NoArgsConstructor
        @AllArgsConstructor
        @JsonIgnoreProperties(ignoreUnknown = true)
        @JsonInclude(JsonInclude.Include.NON_NULL)
        public static class Speech {
            /** 语音合成模型（关联 model_config.id；空表示不朗读）。 */
            private Long modelId;
            /** 语音朗读模式（CLOUD/LOCAL；空表示缺省 CLOUD）。 */
            private String mode;
            /** 本地语音朗读模型 ID（对应清单条目；空表示未选中）。 */
            private String localModelId;
        }

        /** 语音识别（输入）配置。 */
        @Data
        @Builder
        @NoArgsConstructor
        @AllArgsConstructor
        @JsonIgnoreProperties(ignoreUnknown = true)
        @JsonInclude(JsonInclude.Include.NON_NULL)
        public static class Transcription {
            /** 语音识别模型（关联 model_config.id；空表示未选择云端模型）。 */
            private Long modelId;
            /** 语音识别模式（CLOUD/LOCAL；空表示缺省 CLOUD）。 */
            private String mode;
            /** 本地语音识别模型 ID（对应清单条目；空表示未选中）。 */
            private String localModelId;
            /** 识别语言代码（如 zh/en/ja；空表示自动检测）。 */
            private String language;
        }
    }

    /** 团队规模上限与非团队会话的子代理委派开关。 */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class Team {
        /** 团队最大成员数（空则由配置项 lingxi.team.max-member-size 兜底）。 */
        private Integer maxSize;
        /** 非团队会话是否允许委派子代理（空则由缺省兜底）。 */
        private Boolean subAgentMode;
    }

    /** 计划提醒上限。 */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class Plan {
        /** 提醒「还有未完成任务」的次数上限（空则由 PlanReminderPolicy 兜底）。 */
        private Integer maxReminders;
    }

    /** 项目 wiki 的容量上限。 */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class Memory {
        /** 项目 wiki 篇数上限（空则由配置项 lingxi.memory.wiki.max-entries 兜底）。 */
        private Integer wikiMaxEntries;
        /** 单篇 wiki 高水位 token 上限（空则由配置项 lingxi.memory.wiki.max-tokens 兜底）。 */
        private Integer wikiMaxTokens;
    }

    /** 界面主题与字号。 */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class Ui {
        /** 渲染主题（LIGHT/DARK；空由缺省兜底）。 */
        private String theme;
        /** 界面全局字号档位（SMALL/MEDIUM/LARGE/X_LARGE；空由缺省兜底）。 */
        private String fontScale;
    }

    /** 数据目录与技能目录。 */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class Storage {
        /** 数据存储目录（H2 库文件所在目录；空则由配置项 lingxi.data.dir 兜底）。 */
        private String dataDir;
        /** 技能根目录（递归查找 SKILL.md 的根；空则由配置项 lingxi.skill.dir 兜底）。 */
        private String skillDir;
        /** 是否把全局技能清单（~/.agents/skills）一并当技能根（空则由缺省兜底）。 */
        private Boolean loadGlobalSkills;
    }

    /** 插件启停与 single 槽位仲裁偏好。 */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class Plugin {
        /** 插件启停与 single 槽位仲裁偏好 JSON。 */
        private String prefsJson;
    }

    /** Git 偏好：工作树落点。 */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class Git {
        /** 工作树根目录（空则由缺省 ~/.lingxi/worktrees 兜底）。 */
        private String worktreePath;
    }

    /** 用量统计偏好。 */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class ProfileStats {
        /** 统计是否计入定时任务与子代理轮次（空则由缺省兜底）。 */
        private Boolean includeAutomation;
        /** 单日用量超限提醒开关（空则由缺省兜底）。 */
        private Boolean dailyAlertEnabled;
        /** 单日用量阈值（token，空则由缺省兜底）。 */
        private Long dailyAlertThresholdTokens;
        /** 热力图周首日：MONDAY / SUNDAY。 */
        private String weekStartsOn;
        /** 热力图色阶：BLUE / GREEN / GRAY。 */
        private String heatmapPalette;
        /** 业务时区：SYSTEM 或 IANA 时区 ID。 */
        private String businessTimeZone;
    }

    /** 内嵌浏览器与自动化偏好。 */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class Browser {
        /** 是否开启内嵌浏览器 UA 清洗（空则由缺省兜底）。 */
        private Boolean uaSanitization;
        /** 首次调用内置浏览器 MCP 工具时自动展开右侧预览面板。 */
        private Boolean autoOpenPanel;
        /** Agent 操控期间是否在页面内显示虚拟光标与状态胶囊。 */
        private Boolean showAgentHud;
        /** 导航加载 / 等待 / 脚本执行的默认超时（秒）。 */
        private Integer actionTimeoutSec;
        /** 是否允许自动化访问本机回环与局域网地址。 */
        private Boolean allowLocalNetwork;
        /** 禁止自动化访问的域名规则列表。 */
        private List<String> blockedDomains;
        /** 高风险操作（密码框填值、表单提交、页面脚本执行）是否拦截。 */
        private Boolean confirmSensitiveActions;
        /** 地址栏关键词默认搜索引擎。 */
        private String searchEngine;
        /** 自定义搜索引擎模板（含 {q} 占位符）。 */
        private String customSearchUrl;
        /** 网页打开新窗口的方式：tab | external。 */
        private String newWindowBehavior;
        /** 内嵌页面默认缩放百分比（50–200）。 */
        private Integer defaultZoom;
        /** 是否允许在内嵌网页中打开开发者工具。 */
        private Boolean allowDevtools;
        /** 独立代理地址（留空表示跟随系统代理）。 */
        private String proxyUrl;
        /** 网址收藏列表（右侧栏网页面板的书签）；空表示未收藏任何网址。 */
        private List<CollectUrl> collectUrls;

        /** 网址收藏条目。 */
        @Data
        @Builder
        @NoArgsConstructor
        @AllArgsConstructor
        @JsonIgnoreProperties(ignoreUnknown = true)
        @JsonInclude(JsonInclude.Include.NON_NULL)
        public static class CollectUrl {
            /** 收藏的网址（http/https 绝对地址）。 */
            private String url;
            /** 展示标题（空则由主机名回退）。 */
            private String title;
            /** 站点图标地址。 */
            private String favicon;
            /** 收藏时间（epoch 毫秒）。 */
            private Long createdAt;
        }
    }

    /** 桌面宿主行为：本机 Tauri 宿主消费的开关。 */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class Desktop {
        /** 应用运行期间是否阻止系统进入睡眠与息屏（空则由缺省兜底）。 */
        private Boolean keepAwake;
        /** 关闭主窗口时是否隐藏到托盘而不是退出应用（空则由缺省兜底）。 */
        private Boolean hideOnClose;
    }
}
