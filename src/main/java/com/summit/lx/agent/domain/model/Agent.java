package com.summit.lx.agent.domain.model;

import com.summit.core.conf.ReasoningEffortPlan;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.model.AgentPermissionMode;
import lombok.Builder;
import lombok.Getter;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Agent 领域模型 */
@Builder(buildMethodName = "buildRaw")
@Getter
public class Agent {

    /** 名称最大长度 */
    public static final int NAME_MAX_LENGTH = 100;
    /** 描述最大长度 */
    public static final int DESCRIPTION_MAX_LENGTH = 500;
    /** 提示词最大长度 */
    public static final int PROMPT_MAX_LENGTH = 20_000;
    /** 头像最大长度（Emoji 或图片 URL） */
    public static final int AVATAR_MAX_LENGTH = 255;
    /** 单个 Agent 允许配置的工具数量上限 */
    public static final int TOOL_MAX_SIZE = 40;
    /** 单个 Agent 允许预置的技能数量上限：正文直接进上下文，多一篇就多一份预算 */
    public static final int REQUIRED_SKILL_MAX_SIZE = 3;
    /** 状态：正常 */
    public static final int STATUS_ENABLED = 1;    /** 基座模型来源未选定时的一口径拒绝文案：绑定具体模型与显式跟随默认模型二选一。 */
    public static final String MODEL_REQUIRED_MESSAGE = "请为智能体选择基座模型，或勾选「跟随默认模型」";
    /** 权限档位未选定时的统一拒绝文案：绑定具体档位与显式跟随默认档位二选一。 */
    public static final String PERMISSION_MODE_REQUIRED_MESSAGE = "请为智能体选择权限档位，或勾选「跟随默认档位」";

    /** 内置浏览器操控子智能体的主键。 */
    public static final String BUILTIN_KEY_BROWSER_CONTROL = "browser-control";

    /**
     * 内置默认智能体的主键：未指定执行体即由它执行。
     *
     * <p>它与浏览器操控同属随包播种的出厂 Agent。有了它，对话只有「某个 Agent 在执行」一种语义，
     * 不再有「没有 Agent」的第二态。</p>
     */
    public static final String BUILTIN_KEY_DEFAULT = "default";

    private final Long id;
    private final Long uid;
    private String name;
    /** 绑定具体基座模型；与 {@link #followDefaultModel} 互斥，都为空的「未配置模型」态只在历史数据里可能出现。 */
    private Long modelId;
    /**
     * 是否显式跟随默认模型（设置里选中的模型）。
     *
     * <p>只有显式标记为真才读单例默认模型；模型留空<b>不等于</b>跟随 —— 那只是「未配置模型」，
     * 解析时明确报错，不静默回落。</p>
     */
    private boolean followDefaultModel;
    private List<String> toolList;
    /**
     * 本 Agent 每次执行时预喂给模型的技能名（技能名即唯一键）。
     *
     * <p>它让模型不必先 {@code read_skill}：正文由 {@code SKILL_BODY} 动态段下发，
     * 所以这里只存名字，正文每次按当前技能目录现读。</p>
     */
    private List<String> requireSkills;
    private String prompt;
    private String description;
    /** 头像（Emoji 或图片 URL），可空 */
    private String avatar;
    /** 本 Agent 声明的思考强度（框架预设或自定义强度）；{@code null} 表示沿用全局设置。 */
    private String reasoningEffort;
    /** 智能体来源分类（SYSTEM / EXTERNAL / CUSTOM），与 {@code builtinKey} / {@code externalPeerKey} 严格一致。 */
    private AgentKind kind;
    /**
     * 出厂自带的 Agent 的稳定主键（仅 {@link AgentKind#SYSTEM} 使用）；其余为 {@code null}。
     *
     * <p>它由启动期种子写入、不可经接口修改，用于稳定定位默认智能体等系统角色
     * （名字允许用户改，不能按名字查找）。</p>
     */
    private String builtinKey;
    /** 外部标准 ACP 节点标识（仅 {@link AgentKind#EXTERNAL} 使用）；指向 {@code AcpPeer.peerKey}。 */
    private String externalPeerKey;
    /**
     * 是否可作为子代理被委派。
     *
     * <p>它是「通用子代理池」的准入标记：只有为真的 Agent 才会出现在非团队会话的可委派目录里，
     * 也是委派入口的严格校验依据。团队模式不走这个标记 —— 团队会话的委派目标来自团队名单。</p>
     */
    private boolean delegatable;
    /**
     * 本 Agent 执行时的权限档位：命令审批与工作区访问边界都由它派生。
     *
     * <p>与 {@link #followDefaultPermission} 互斥：跟随默认档位时这里是 {@code null}（未自定义），
     * 两个方向由 {@link #changePermissionBinding} 一次写完。</p>
     */
    private AgentPermissionMode permissionMode;
    /**
     * 是否显式跟随默认档位（未自定义权限）。
     *
     * <p>继承口径：根执行继承内置默认智能体的档位（全局权限），子执行继承父执行的生效档位。
     * 内置默认智能体不允许跟随 —— 它的档位就是全局档位。</p>
     */
    private boolean followDefaultPermission;
    /** 状态: 1正常 0禁用 */
    private Integer status;

    /**
     * 本 Agent 单次执行允许的最大模型轮数；{@code null} 表示未声明，沿用框架默认（500）。
     *
     * <p>根执行与子执行都认它：根请求在 {@code RequestPreparer} 落值，委派在
     * {@code SubAgentRequestFactory} 落值，缺省时不写请求，交由框架默认兜底。</p>
     */
    private Integer maxSteps;
    private Instant updateAt;
        private Instant createAt;

    /** 返回智能体来源分类（构造期已按一致性判据落定，必非空）。 */
    public AgentKind effectiveKind() {
        return kind;
    }

    /** 是否为外部智能体：执行路由层的唯一分流判据。 */
    public boolean isExternal() {
        return kind == AgentKind.EXTERNAL;
    }

    /** 是否为系统内置智能体。 */
    public boolean isSystem() {
        return kind == AgentKind.SYSTEM;
    }

    /** 是否为内置默认智能体：会话未指定执行体时唯一的执行体。 */
    public boolean isBuiltinDefault() {
        return isSystem() && BUILTIN_KEY_DEFAULT.equals(builtinKey);
    }

    /** 同步外部 ACP 节点的元数据镜像（仅外部智能体使用）。 */
    public void syncExternalProfile(String peerKey, String name, String description, boolean enabled) {
        if (!isExternal()) {
            throw new ClientException("仅外部智能体支持同步外部连接配置");
        }
        this.externalPeerKey = peerKey;
        this.name = (name == null || name.isBlank()) ? peerKey : name.trim();
        this.description = description == null ? "" : description.trim();
        this.delegatable = enabled;
        this.status = enabled ? STATUS_ENABLED : 0;
        update();
    }

    /** 名称必填；空白或超长一律拒绝，不静默丢弃（静默丢弃会让调用方误判为已生效）。 */
    public void changeName(String name) {
        if (name == null || name.isBlank()) throw new ClientException("Agent名称不能为空");
        if (name.trim().length() > NAME_MAX_LENGTH)
            throw new ClientException("Agent名称长度不能超过" + NAME_MAX_LENGTH);
        this.name = name;
        update();
    }

    /**
     * 写入基座模型来源：两个方向互斥，写完不留「既跟随又绑定」的混合态。
     *
     * @param modelId           具体模型；{@code followDefaultModel} 为真时忽略
     * @param followDefaultModel 为真则清掉已绑定的模型，运行期读单例设置的默认模型；
     *                           为假则必须给出具体模型，否则拒成业务错误
     */
    public void changeModelBinding(Long modelId, boolean followDefaultModel) {
        if (followDefaultModel) {
            this.modelId = null;
            this.followDefaultModel = true;
            update();
            return;
        }
        if (modelId == null || modelId <= 0) throw new ClientException(MODEL_REQUIRED_MESSAGE);
        this.modelId = modelId;
        this.followDefaultModel = false;
        update();
    }

    /**
     * 思考强度：{@code null} 表示回到「沿用全局设置」。
     *
     * <p>命中框架预设即预设强度，其余按框架判据作为自定义强度原样透传；形态不合法当场拒，
     * 否则界面显示「已设置」而实际下发的是另一个值。</p>
     */
    public void changeReasoningEffort(String reasoningEffort) {
        if (reasoningEffort != null && ReasoningEffortPlan.invalidValueReason(reasoningEffort) != null) {
            throw new ClientException("思考强度取值不合法：须为不含空白与控制字符的单个词，长度不超过 "
                    + ReasoningEffortPlan.MAX_STRENGTH_LENGTH + "，收到 " + reasoningEffort);
        }
        this.reasoningEffort = reasoningEffort;
        update();
    }

    /**
     * 写入单次执行的最大轮数：{@code null} 表示清掉声明（回到框架默认），其余必须是正整数。
     *
     * <p>非正数当场拒：0 或负数会让执行一启动就停，静默接受等于留一个看起来配好了的坏值。</p>
     */
    public void changeMaxSteps(Integer maxSteps) {
        if (maxSteps != null && maxSteps <= 0)
            throw new ClientException("最大循环轮数必须是正整数，收到 " + maxSteps);
        this.maxSteps = maxSteps;
        update();
    }

    /**
     * 写入启停状态：默认智能体不允许禁用。
     *
     * <p>它是未指定智能体时唯一的执行体，禁用等于让未绑定执行体的会话没有落点。</p>
     */
    public void changeStatus(int status) {
        if (isBuiltinDefault() && status != STATUS_ENABLED)
            throw new ClientException("默认智能体不支持禁用：会话未指定智能体时由它执行");
        this.status = status;
        update();
    }

    /**
     * 写入权限来源：两个方向互斥，写完不留「既跟随又带档位」的混合态。
     *
     * @param permissionMode          具体档位；{@code followDefaultPermission} 为真时忽略
     * @param followDefaultPermission 为真则清掉已绑定档位，运行期按继承口径解析；
     *                                为假则必须给出具体档位，否则拒成业务错误
     */
    public void changePermissionBinding(AgentPermissionMode permissionMode, boolean followDefaultPermission) {
        if (followDefaultPermission) {
            if (isBuiltinDefault())
                throw new ClientException("默认智能体不支持跟随默认档位：它的权限档位就是全局档位，请直接选择档位");
            this.permissionMode = null;
            this.followDefaultPermission = true;
            update();
            return;
        }
        if (permissionMode == null) throw new ClientException(PERMISSION_MODE_REQUIRED_MESSAGE);
        this.permissionMode = permissionMode;
        this.followDefaultPermission = false;
        update();
    }

    /** 提示词必填。 */
    public void changePrompt(String prompt) {
        if (prompt == null || prompt.isBlank()) throw new ClientException("提示词不能为空");
        if (prompt.trim().length() > PROMPT_MAX_LENGTH)
            throw new ClientException("提示词长度不能超过" + PROMPT_MAX_LENGTH);
        this.prompt = prompt;
        update();
    }

    /** 追加单个工具；空名、超量或重复一律拒绝。 */
    public void addTool(String toolName) {
        if (toolName == null || toolName.isBlank()) throw new ClientException("工具名称不能为空");
        if (toolList == null) toolList = new ArrayList<>();
        if (toolList.size() >= TOOL_MAX_SIZE)
            throw new ClientException("工具数量不能超过" + TOOL_MAX_SIZE);
        String name = toolName.trim();
        if (toolList.contains(name)) throw new ClientException("工具不允许重复: " + name);
        toolList.add(name);
        update();
    }

    /**
     * 整体替换工具清单；null 视为非法调用，超量或含空白项一律拒绝。
     *
     * <p>重复项与「是否已注册」属入口校验（{@code AgentValidator}）的职责，本方法只守住结构不变量。</p>
     */
    public void changeTools(Collection<String> tools) {
        if (tools == null) throw new ClientException("工具列表不能为空");
        if (tools.size() > TOOL_MAX_SIZE)
            throw new ClientException("工具数量不能超过" + TOOL_MAX_SIZE);
        for (String tool : tools) {
            if (tool == null || tool.isBlank()) throw new ClientException("工具名称不能为空");
        }
        this.toolList = new ArrayList<>(tools);
        update();
    }

    /**
     * 整体替换预置技能清单；null 视为非法调用，超量、空白项与重复项一律拒绝。
     *
     * <p>技能是否存在属入口校验（{@code AgentValidator}）的职责：技能能力可能没开、同名项可能被
     * 别的技能根覆盖，那是目录状态，不是记录本身的结构不变量。</p>
     */
    public void changeRequireSkills(Collection<String> skills) {
        if (skills == null) throw new ClientException("预置技能列表不能为空");
        if (skills.size() > REQUIRED_SKILL_MAX_SIZE)
            throw new ClientException("预置技能数量不能超过" + REQUIRED_SKILL_MAX_SIZE);
        Set<String> seen = new HashSet<>();
        List<String> names = new ArrayList<>(skills.size());
        for (String skill : skills) {
            if (skill == null || skill.isBlank()) throw new ClientException("技能名称不能为空");
            String name = skill.trim();
            if (!seen.add(name)) throw new ClientException("预置技能不允许重复: " + name);
            names.add(name);
        }
        this.requireSkills = names;
        update();
    }

    public void changeDescription(String description) {
        if (description == null) throw new ClientException("Agent描述不能为空");
        if (description.length() > DESCRIPTION_MAX_LENGTH)
            throw new ClientException("Agent描述长度不能超过" + DESCRIPTION_MAX_LENGTH);
        this.description = description;
        update();
    }

    /** 头像允许清空（传空串即清除）；超长拒绝，与本类其它变更方法口径一致。 */
    public void changeAvatar(String avatar) {
        if (avatar == null) throw new ClientException("Agent头像不能为空");
        if (avatar.length() > AVATAR_MAX_LENGTH)
            throw new ClientException("Agent头像长度不能超过" + AVATAR_MAX_LENGTH);
        this.avatar = avatar.isEmpty() ? null : avatar;
        update();
    }

    /** 切换「可作为子代理被委派」标记；默认智能体就是会话自己，不接受设为通用子代理。 */
    public void changeDelegatable(boolean delegatable) {
        if (isBuiltinDefault() && delegatable)
            throw new ClientException("默认智能体不支持设为通用子代理：它就是会话自己，不能成为被委派的目标");
        this.delegatable = delegatable;
        update();
    }

    public void update(){
        this.updateAt = Instant.now();
    }

    /** 是否为可用状态（历史数据的 status 可能为空，视为可用） */
    public boolean enabled() {
        return status == null || status == STATUS_ENABLED;
    }

    /**
     * 构造收口：确保分类与结构主键一致，阻止矛盾态进入领域模型。
     *
     * <p>{@code buildRaw()} 是 Lombok 直接落值的旁路，跳过本判据；除本类 {@link #build()} 外不得调用。</p>
     */
    public static class AgentBuilder {
        public Agent build() {
            this.kind = AgentKind.requireConsistent(this.kind, this.builtinKey, this.externalPeerKey);
            return buildRaw();
        }
    }
}
