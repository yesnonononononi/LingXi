package com.summit.dp.user_configs.infrastructure.persistence.po;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** UserConfig 持久化对象（单例行：主键固定为 1，表上无自增，见 chk_user_configs_singleton） */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("user_configs")
public class UserConfigPO {
    /** 单例行主键恒为 {@code LocalInstance.SETTINGS_ROW_ID}；表列非自增，必须显式赋值（INPUT）。 */
    @TableId(type = IdType.INPUT)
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
    /** 本实例全局选中的 Agent（关联 agent.id；空表示未选择） */
    private Long agentId;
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
    /** 专用压缩模型（关联 model_config.id；空表示沿用对话模型做摘要） */
    private Long compactModelId;
    /** 指令预测模型（关联 model_config.id；空表示未启用指令预测） */
    private Long predicateModelId;
    private Long imageModelId;
    private Integer imageGenerationMaxCalls;
    /** 界面全局字号档位（SMALL/MEDIUM/LARGE/X_LARGE；空表示未设置，读取归一为 MEDIUM） */
    private String fontScale;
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
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String pluginPrefsJson;

    private Integer status;
    private Instant createTime;
    private Instant updateTime;
}
