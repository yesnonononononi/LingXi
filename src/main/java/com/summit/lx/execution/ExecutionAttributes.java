package com.summit.lx.execution;

import java.util.*;

/** Business identity carried through the framework as opaque request attributes. */
public final class ExecutionAttributes {
    public static final String SESSION_ID = "lingxi.session_id";
    /** 协作根会话 id：子执行由委派方下行写入，根执行没有该属性（其 SESSION_ID 即根会话 id）。 */
    public static final String ROOT_SESSION_ID = "lingxi.root_session_id";
    public static final String AGENT_ID = "lingxi.agent_id";
    public static final String MODEL_CONFIG_ID = "lingxi.model_config_id";
    /** 本次模型配置的识图声明，随执行快照固定，工具执行时再次校验。 */
    public static final String MODEL_VISION = "lingxi.model_vision";
    /** 本次执行绑定的工作目录绝对路径；未绑定项目时缺失。 */
    public static final String CWD = "lingxi.cwd";
    public static final String ROOT_EXECUTION_ID = "lingxi.root_execution_id";
    public static final String TEAM_ID = "lingxi.team_id";
    public static final String LAST_RESUME_SUPPLEMENT_ID = "lingxi.last_resume_supplement_id";
    /** 无人值守模式标识：定时任务执行全程置为 true，禁止进入人工审批/提问/目标挂起。 */
    public static final String UNATTENDED = "lingxi.unattended";
    /**
     * {@code /plan} 单轮规划标识：标记本轮由 {@code /plan} 快捷命令发起、处于临时只读压制态。
     *
     * <p>生命周期：
     * <ul>
     *   <li><b>谁置位</b>：{@code RequestPreparer#attributes} 在 {@code context.plan()} 为真时写入 {@code Boolean.TRUE}；</li>
     *   <li><b>谁清除</b>：{@code PlanApprovalPermissionReloader} 在 PLAN 卡片 {@code APPROVE} 解除临时只读压制、
     *       并随检查点落库时移除该键；</li>
     *   <li><b>清不掉会怎样</b>：未获批（拒绝/取消/失败/自然结束）时执行直接进入终态不再恢复；
     *       同一批准命令重放时决策引擎走幂等分支返回首次结论，不会重复触发解禁。</li>
     * </ul></p>
     */
    public static final String PLAN_MODE = "lingxi.plan_mode";
    /** 所属定时任务 ID（仅定时任务执行携带，供监听器/追踪器关联）。 */
    public static final String SCHEDULED_TASK_ID = "lingxi.scheduled_task_id";
    /**
     * 本轮已投递、但回执还没落库的协作邮件消息 id 集合。
     *
     * <p>作用只有两个：同一轮内后续模型调用据此去重（防止同一执行反复注入同一封），
     * 以及给检查点保存路径一个「这一批要写回执」的清单。它<b>不是</b>跨轮权威判据 ——
     * 权威判据是 {@code email_message_receipt} 表，重启后由回执重新证明。
     * 也正因为它跟着检查点走，回执才会和检查点在同一事务里提交。</p>
     */
    public static final String DELIVERED_MAIL_IDS = "lingxi.delivered_mail_ids";

    private ExecutionAttributes() { }

    /** 读取字符串属性，缺失或空白返回 {@code null}。 */
    public static String readString(Map<String, Object> attributes, String key) {
        if (attributes == null || key == null) {
            return null;
        }
        Object raw = attributes.get(key);
        if (raw == null) {
            return null;
        }
        String text = String.valueOf(raw).trim();
        return text.isEmpty() ? null : text;
    }


    /**
     * 读取属性并转成 {@code Long}。
     *
     * <p>属性值可能是业务侧写入的 {@code String}，也可能是执行快照 JSON 往返后被反序列化成的数值，
     * 因此统一经 {@code String.valueOf} 解析。缺失、空白或不可解析一律返回 {@code null}——
     * 这里只负责解析，是否「跳过」还是「报错」由调用方决定，不在此抛异常。</p>
     *
     * @param attributes 请求/工具执行携带的不透明属性
     * @param key        属性键，见本类常量
     * @return 解析出的 {@code Long}；无法解析返回 {@code null}
     */
    public static Long readLong(Map<String, Object> attributes, String key) {
        if (attributes == null || key == null) {
            return null;
        }
        Object raw = attributes.get(key);
        return raw == null ? null : parseLong(String.valueOf(raw));
    }

    /**
     * 本次协作的根执行 ID。
     *
     * <p>子执行由委派方写入 {@link #ROOT_EXECUTION_ID}，取该属性即为根执行；
     * 根执行自身没有该属性（{@code ExecutionContext.root} 的 rootExecutionId 为 null，
     * 序列化时被跳过），此时回落到当前执行 ID。根执行与子执行由此得到<b>同一个</b>值，
     * 这正是邮箱业务键的一半。</p>
     *
     * @param attributes         请求/循环上下文携带的不透明属性
     * @param currentExecutionId 当前执行 ID
     * @return 协作根执行 ID；无法解析返回 {@code null}
     */
    public static Long workflowExecutionId(Map<String, Object> attributes, String currentExecutionId) {
        Long root = readLong(attributes, ROOT_EXECUTION_ID);
        return root != null ? root : parseLong(currentExecutionId);
    }

    /**
     * 邮箱业务键：本次协作的根<b>会话</b> id。
     *
     * <p><b>为什么键是根会话而不是根执行</b>：根执行会随每轮 {@code beginRoot} 换一个新 id，
     * 邮箱若按旧的根执行 id 存，下一轮执行永远查不到它 —— 邮件会永久停在 {@code PENDING}。
     * 提升到根会话 id 后，同一会话下的各轮执行共享同一把邮箱键，投递与消费天然对齐。</p>
     *
     * <p>子执行由委派方下行写入 {@link #ROOT_SESSION_ID}，取其即为根会话 id；根执行没有该属性，
     * 回落 {@link #SESSION_ID}（根执行的会话就是根会话）。因此解析只读属性、不查库。</p>
     *
     * <p>它是邮箱业务键的第一列（隔离作用域）；第二列是 {@link #mailboxOwnerSessionId}。</p>
     *
     * @param attributes 请求/工具执行携带的不透明属性
     * @return 根会话 id；无法解析返回 {@code null}
     */
    public static Long mailboxSessionId(Map<String, Object> attributes) {
        Long root = readLong(attributes, ROOT_SESSION_ID);
        return root != null ? root : readLong(attributes, SESSION_ID);
    }

    /**
     * 邮箱归属会话：本执行所在会话（主理人取根会话，子执行取子会话）。
     *
     * <p>邮箱按<b>会话</b>归属（业务键 {@code (根会话, 收件会话)}），因此消费方读的就是自己会话的邮箱；
     * 同一根下同一 Agent 的多路并行子会话各读各的，不会互抢。</p>
     *
     * @param attributes 请求/工具执行携带的不透明属性
     * @return 邮箱归属会话 id；没有会话标识时返回 {@code null}
     */
    public static Long mailboxOwnerSessionId(Map<String, Object> attributes) {
        return readLong(attributes, SESSION_ID);
    }

    /**
     * 邮箱角色：邮箱归属会话绑定的 Agent。
     *
     * <p><b>只用于展示与角色快照</b>，不参与邮箱路由（路由认 {@link #mailboxOwnerSessionId}）。
     * 每个执行从请求准备阶段起就带着 {@code AGENT_ID}（未指定执行体的会话由内置默认智能体承载），
     * 因此这里只是取值，没有兜底槽位。</p>
     *
     * @param attributes 请求/工具执行携带的不透明属性
     * @return 角色 id（Agent id）；缺失时为 {@code null}
     */
    public static Long mailboxRoleId(Map<String, Object> attributes) {
        return readLong(attributes, AGENT_ID);
    }

    /**
     * 读取属性并解析成 {@code Long} 列表：容忍单值、集合与逗号分隔文本三种形态。
     *
     * <p>为什么要容忍三种：属性会经执行快照 JSON 往返（集合可能落成数组），
     * 也可能被手工写成一个标量。这里只负责解析，解析不出来的元素直接丢弃，由调用方决定语义。</p>
     *
     * @param attributes 请求/工具执行携带的不透明属性
     * @param key        属性键，见本类常量
     * @return 解析出的 id 列表（保持原顺序，去重）；无值返回空列表
     */
    public static List<Long> readLongs(Map<String, Object> attributes, String key) {
        if (attributes == null || key == null) {
            return List.of();
        }
        Object raw = attributes.get(key);
        if (raw == null) {
            return List.of();
        }
        Set<Long> values = new LinkedHashSet<>();
        if (raw instanceof Collection<?> items) {
            for (Object item : items) {
                addParsed(values, item);
            }
            return List.copyOf(values);
        }
        String text = String.valueOf(raw);
        if (text.contains(",")) {
            for (String part : text.split(",")) {
                addParsed(values, part);
            }
            return List.copyOf(values);
        }
        addParsed(values, text);
        return List.copyOf(values);
    }

    private static void addParsed(Set<Long> values, Object raw) {
        Long parsed = parseLong(raw == null ? null : String.valueOf(raw));
        if (parsed != null) {
            values.add(parsed);
        }
    }

    /** 判断本次执行是否处于无人值守模式（兼容 Boolean 与字符串序列化形态）。 */
    public static boolean isUnattended(Map<String, Object> attributes) {
        if (attributes == null) {
            return false;
        }
        Object raw = attributes.get(UNATTENDED);
        if (raw instanceof Boolean flag) {
            return flag;
        }
        return raw != null && Boolean.parseBoolean(String.valueOf(raw).trim());
    }

    /** 判断本次执行是否处于 {@code /plan} 临时只读规划态（兼容 Boolean 与字符串序列化形态）。 */
    public static boolean isPlanMode(Map<String, Object> attributes) {
        if (attributes == null) {
            return false;
        }
        Object raw = attributes.get(PLAN_MODE);
        if (raw instanceof Boolean flag) {
            return flag;
        }
        return raw != null && Boolean.parseBoolean(String.valueOf(raw).trim());
    }

    /** 宽松解析：非数字（含 null、空白、雪花 ID 之外的脏值）一律返回 null，不抛异常。 */
    private static Long parseLong(String text) {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        try {
            return Long.valueOf(trimmed);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
