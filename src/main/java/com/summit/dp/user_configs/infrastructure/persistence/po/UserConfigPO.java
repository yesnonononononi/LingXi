package com.summit.dp.user_configs.infrastructure.persistence.po;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * UserConfig 的 JSON 记录类型（settings.json 里的单条记录）。
 *
 * <p>库里已不再有 {@code user_configs} 表（V44 退休）：本类只承担 JSON 序列化，
 * 主键固定为 {@code LocalInstance.SETTINGS_ROW_ID}，单例约束由仓储的插入校验保证。</p>
 *
 * <p>{@code ignoreUnknown} 是必须的：旧版本写下的 settings.json 里可能还留着已被移除的键
 * （如执行体迁到会话后的 {@code agentId}），忽略未知键才能把其它字段读出来；首次回写时那些旧键自然消失。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class UserConfigPO {
    /** 单例记录主键恒为 {@code LocalInstance.SETTINGS_ROW_ID}，插入时必须显式赋值。 */
    private Long id;
    private String workspaceType;
    /** 统一总权限档位（空值时兼容读取历史 commandApprovalPolicy / accessMode） */
    private String permissionMode;
    /** 历史命令放行档位（仅用于老数据迁移读取） */
    private String commandApprovalPolicy;
    /** 历史会话访问档位（仅用于老数据迁移读取） */
    private String accessMode;
    /** 提醒"还有未完成任务"的次数上限（缺省由 PlanReminderPolicy 兜底） */
    private Integer planMaxReminders;
    /** 当前用户选中的模型（关联 model_config.id；空表示未选择） */
    private Long modelId;
    /** 模型最大 Token 数（空则由模型/框架缺省兜底） */
    private Integer maxTokens;
    /** 思考深度/推理等级（空则由模型/框架缺省兜底） */
    private String reasoningEffort;
    /** 渲染主题 */
    private String renderTheme;
    /** 数据存储目录（H2 库文件所在目录；空则由配置项 lingxi.data.dir 兜底） */
    private String dataDir;
    /** 技能根目录（递归查找 SKILL.md 的根；空则由配置项 lingxi.skill.dir 兜底） */
    private String skillDir;
    /** 团队最大成员数（空则由配置项 lingxi.team.max-member-size 兜底） */
    private Integer teamSize;
    /** 项目 wiki 篇数上限（空则由配置项 lingxi.memory.wiki.max-entries 兜底） */
    private Integer wikiMaxEntries;
    /** 单篇 wiki 高水位 token 上限（空则由配置项 lingxi.memory.wiki.max-tokens 兜底） */
    private Integer wikiMaxTokens;
    /** 文本旁路模型（关联 model_config.id；空表示未配置，所有旁路功能静默跳过） */
    private Long bypassModelId;
    /** 旁路开关：上下文压缩（空表示未设置，读取归一为 false=关闭） */
    private Boolean bypassCompaction;
    /** 旁路开关：指令预测（空表示未设置，读取归一为 false=关闭） */
    private Boolean bypassPrediction;
    /** 旁路开关：会话命名（空表示未设置，读取归一为 false=关闭） */
    private Boolean bypassSessionNaming;
    private Long imageModelId;
    private Integer imageGenerationMaxCalls;
    /** 语音合成模型（关联 model_config.id；空表示不朗读） */
    private Long speechModelId;
    /** 语音识别模型（关联 model_config.id；空表示不支持语音输入） */
    private Long transcriptionModelId;
    /** 界面全局字号档位（SMALL/MEDIUM/LARGE/X_LARGE；空表示未设置，读取归一为 MEDIUM） */
    private String fontScale;
    /** 单次模型请求的上下文窗口档位（256k/300k/512k/1m；空表示未设置，读取归一为 256k） */
    private String contextWindow;
    /** 普通模型请求是否流式输出（空表示未设置，读取归一为 true=流式） */
    private Boolean streamChat;
    /** 非团队会话是否允许委派子代理（空表示未设置，读取归一为 false=关闭） */
    private Boolean subAgentMode;
    /** 执行收口后是否自动旁路沉淀记忆（空表示未设置，读取归一为 false=关闭） */
    private Boolean autoMemoryDistill;
    /** 一次模型调用失败后的最大重放次数（空表示未设置，读取归一为 3；0 = 不重试） */
    private Integer modelMaxRetries;
    /** 相邻两次重放的最长等待间隔毫秒数（空表示未设置，读取归一为 10 秒） */
    private Integer modelMaxRetryDelayMs;
    /** 插件启停与 single 槽位仲裁偏好 JSON */
    private String pluginPrefsJson;

    private Integer status;
    private Instant createTime;
    private Instant updateTime;
}
