package com.summit.lx.tools.application.port;


import com.summit.lx.tools.application.vo.ToolCategory;
import com.summit.kernel.tools.gateway.CallToolExecutor;
import com.summit.kernel.tools.mcp.ListMcpToolsExecutor;
import com.summit.kernel.tools.search.SearchToolExecutor;
import com.summit.kernel.tools.skill.ReadSkillTool;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** 工具目录：Agent 可配置工具的唯一合法来源。 */
public interface ToolCatalog {

    /** 委派（召唤子 Agent）工具名：仅指挥者可用 */
    String CALL_SUB_AGENT = "call_sub_agent";

    String CREATE_PLAN = "create_plan";

    String SEND_MAIL_TO_AGENT = "send_mail_to_agent";

    /** 查看队员运行状态：只读，不唤醒任何执行 */
    String PEEK_TEAMMATE_STATE = "peek_teammate_state";

    /** 终止子代理执行：与用户点「停止」走同一条取消链路，只把范围收到一个子会话 */
    String TERMINATE_SUB_AGENT = "terminate_sub_agent";

    /** 终端命令工具名 */
    String EXECUTE_COMMAND = "execute_command";
    String MANAGE_COMMAND = "manage_command";

    /** 执行清单工具名：多步任务的可维护待办，与审批计划 {@link #CREATE_PLAN} 语义不同 */
    String CREATE_CHECKLIST = "create_checklist";
    String GET_CURRENT_CHECKLIST = "get_current_checklist";
    /** 按 ID 审计任意状态（含已删除）的清单历史：只读，不参与「写工具自动补 reader」的注入。 */
    String GET_CHECKLIST = "get_checklist";
    String UPDATE_CHECKLIST_STEP = "update_checklist_step";
    String MODIFY_CHECKLIST = "modify_checklist";
    String DELETE_CHECKLIST = "delete_checklist";

    /** 读文件工具名 */
    String READ_FILE = "read_file";

    /** 读文档工具名：提取工作区 Office 文档（docx/pptx/xlsx）或文本内容 */
    String READ_DOCUMENT = "read_document";

    /** 按内容检索工作区文件（只读） */
    String SEARCH_FILES = "search_files";

    String LOAD_MEMORY = "load_memory";
    String SEARCH_WIKI = "search_wiki";
    /** 整篇写入项目 wiki：新建 / 全文覆盖 / 末尾追加 */
    String WRITE_WIKI = "write_wiki";
    /** 局部修改项目 wiki 的一小段：与 edit_file 同一套编辑语义，落盘与提醒归记忆域 */
    String EDIT_WIKI = "edit_wiki";
    String WRITE_USER_MEMORY = "write_user_memory";

    /** 读图片工具名：把工作区里的一张图送入模型上下文 */
    String READ_IMAGE = "read_image";
    String GENERATE_IMAGE = "generate_image";

    /** 改文件工具名 */
    String EDIT_FILE = "edit_file";

    /** 整文件写入工具名：新建、全文替换、头插、追加，都不需要锚点 */
    String WRITE_FILE = "write_file";

    /** 删除文件工具名 */
    String DELETE_FILE = "delete_file";

    String REQUIRE_CHOICE = "require_choice";

    /**
     * 定时任务工具：模型在用户明确要求「定时/周期执行」时建任务，或先看已有任务避免重复建；
     * 维护侧给修改与删除两件，让模型不必把「改一下」变成「删了重建」。
     *
     * <p>写任务的三件带副作用（会周期跑无人值守执行），只读档位会被并发策略剔除；无人值守会话里
     * 四件全被剔除 —— 否则定时任务能自我繁殖、自我改写。</p>
     */
    String CREATE_SCHEDULED_TASK = "create_scheduled_task";
    String LIST_SCHEDULED_TASKS = "list_scheduled_tasks";
    String UPDATE_SCHEDULED_TASK = "update_scheduled_task";
    String DELETE_SCHEDULED_TASK = "delete_scheduled_task";

    /**
     * 默认智能体的出厂工具清单：随包播种进内置默认智能体的 Agent 记录，不再由工具加工层
     * 按一个布尔开关临时拼入。
     *
     * <p>这些工具都不带身份前置条件——不需要团队、不需要 Agent 绑定；协作类工具刻意不在列：
     * 它们要么需要团队（{@code call_sub_agent}），要么需要发件人身份（{@code send_mail_to_agent}），
     * 给了也只会一调用就报错。</p>
     *
     * <p>执行清单工具也在列：它们只依赖会话归属（执行上下文自带），
     * 且 Agent 必须能自发记录与推进步骤，否则收尾提醒就无从判定「还剩什么没做」。</p>
     *
     * <p>计划工具也在列：它和 {@link #REQUIRE_CHOICE} 同类，无写副作用，只登记一张待批准的卡片。
     * 工具清单是提示词稳定前缀的一部分，不应随「是否勾选计划模式」变化。</p>
     *
     * <p>只读档位不必在这里分叉：工具加工层会按注册表的只读标记剔除写工具，
     * 并按档位的终端开关剔除终端工具 —— 只读档下写文件工具与终端工具都不可用。</p>
     */
    List<String> DEFAULT_AGENT_TOOLS =
            List.of(EXECUTE_COMMAND, MANAGE_COMMAND, READ_FILE, READ_DOCUMENT, SEARCH_FILES, LOAD_MEMORY, SEARCH_WIKI,
                    WRITE_WIKI, EDIT_WIKI, WRITE_USER_MEMORY, EDIT_FILE, WRITE_FILE, DELETE_FILE, REQUIRE_CHOICE,
                    CREATE_PLAN, CREATE_CHECKLIST, GET_CURRENT_CHECKLIST, GET_CHECKLIST, UPDATE_CHECKLIST_STEP,
                    MODIFY_CHECKLIST, DELETE_CHECKLIST, CREATE_SCHEDULED_TASK, LIST_SCHEDULED_TASKS,
                    UPDATE_SCHEDULED_TASK, DELETE_SCHEDULED_TASK);

    /**
     * 按需披露的工具清单：授权仍然成立（Agent 勾选即可用），但仅对<b>内置默认智能体</b>
     * （{@code deferRareTools = true}）在运行时<b>不随请求下发声明</b> ——
     * 名字与一行描述进每轮的 {@code <context>} 动态段，schema 由模型经 {@code search_tool} 取，
     * 调用统一经 {@link #CALL_TOOL} 网关；自定义 Agent 与子代理按显式配置原样常驻声明。
     *
     * <p>入选依据是实测调用频次与声明体量：声明表是每轮都付的固定开销，低频工具挪出声明表既不
     * 动提示词前缀缓存，也不丢能力。刻意不在列的三类：角色注入的协作工具（委派与邮件是团队主路径）、
     * 本轮上下文注入的工具（读图与生图按能力开关），以及 {@link #CREATE_PLAN}（schema 极小、与
     * {@link #REQUIRE_CHOICE} 同属无写副作用交互卡片，常驻可避免 {@code /plan} 边界打穿前缀缓存）。</p>
     */
    Set<String> DEFERRED_TOOLS = Set.of(
            WRITE_WIKI, EDIT_WIKI, WRITE_USER_MEMORY, GET_CHECKLIST, MODIFY_CHECKLIST, DELETE_CHECKLIST,
            CREATE_SCHEDULED_TASK, LIST_SCHEDULED_TASKS, UPDATE_SCHEDULED_TASK, DELETE_SCHEDULED_TASK);

    /**
     * 工具检索工具名。实现归框架侧（{@code harness-kernel-tools} 的 {@link SearchToolExecutor}）。
     *
     * <p>内核工具由框架默认注册、恒准入，业务侧<b>不再往 toolList 里写</b>；这里的常量只为测试与
     * 配置核对提供唯一真源，名字改动时编译期就会红。</p>
     */
    String SEARCH_TOOL = SearchToolExecutor.NAME;

    /** MCP 工具清单工具名，与 {@link #SEARCH_TOOL} 同属内核工具，同样只做名字转发。 */
    String LIST_MCP_TOOLS = ListMcpToolsExecutor.NAME;

    /**
     * 工具调用网关名：本轮未声明的工具（远端 MCP 工具与按需披露的本地工具）不单独进入模型工具表，
     * 模型拿到名字与 schema 后统一经它转发。实现归框架侧（{@code harness-kernel-tools} 的
     * {@link CallToolExecutor}），这里是名字转发。
     */
    String CALL_TOOL = CallToolExecutor.NAME;

    /**
     * Skill 正文读取工具名。实现归框架侧（{@code harness-kernel-tools} 的 {@link ReadSkillTool}），
     * 与上面三个同属内核工具：请求里只下发 {@code skillConfig}，名单里不写它。
     */
    String READ_SKILL = ReadSkillTool.NAME;

    /**
     * 上下文压缩工具名。实现归框架侧（{@code harness-kernel-tools} 的上下文压缩自动装配），
     * 框架侧只有字面量没有常量类，这里补一份登记，配置目录按名字能查到分组。
     */
    String COMPACT_CONTEXT = "compact_context";

    /**
     * 工具名 → 配置分组：配工具界面的分段唯一判据。
     *
     * <p>新增工具必须在这里登记，否则会静默落到 {@link ToolCategory#OTHER}（工具不会消失，
     * 只是排到最后）；{@code ToolCategoryMappingTest} 反射遍历本接口全部工具名常量，漏登记即红。</p>
     */
    Map<String, ToolCategory> CATEGORY_BY_TOOL = Map.ofEntries(
            // 文件系统
            Map.entry(READ_FILE, ToolCategory.FILE_SYSTEM),
            Map.entry(READ_DOCUMENT, ToolCategory.FILE_SYSTEM),
            Map.entry(SEARCH_FILES, ToolCategory.FILE_SYSTEM),
            Map.entry(EDIT_FILE, ToolCategory.FILE_SYSTEM),
            Map.entry(WRITE_FILE, ToolCategory.FILE_SYSTEM),
            Map.entry(DELETE_FILE, ToolCategory.FILE_SYSTEM),
            // 图片
            Map.entry(READ_IMAGE, ToolCategory.IMAGE),
            Map.entry(GENERATE_IMAGE, ToolCategory.IMAGE),
            // 终端命令
            Map.entry(EXECUTE_COMMAND, ToolCategory.COMMAND),
            Map.entry(MANAGE_COMMAND, ToolCategory.COMMAND),
            // 记忆与 wiki
            Map.entry(LOAD_MEMORY, ToolCategory.MEMORY_WIKI),
            Map.entry(SEARCH_WIKI, ToolCategory.MEMORY_WIKI),
            Map.entry(WRITE_WIKI, ToolCategory.MEMORY_WIKI),
            Map.entry(EDIT_WIKI, ToolCategory.MEMORY_WIKI),
            Map.entry(WRITE_USER_MEMORY, ToolCategory.MEMORY_WIKI),
            // 执行清单
            Map.entry(CREATE_CHECKLIST, ToolCategory.CHECKLIST),
            Map.entry(GET_CURRENT_CHECKLIST, ToolCategory.CHECKLIST),
            Map.entry(GET_CHECKLIST, ToolCategory.CHECKLIST),
            Map.entry(UPDATE_CHECKLIST_STEP, ToolCategory.CHECKLIST),
            Map.entry(MODIFY_CHECKLIST, ToolCategory.CHECKLIST),
            Map.entry(DELETE_CHECKLIST, ToolCategory.CHECKLIST),
            // 计划与交互
            Map.entry(CREATE_PLAN, ToolCategory.PLAN),
            Map.entry(REQUIRE_CHOICE, ToolCategory.PLAN),
            // 子代理协作（委派与终止不在配置目录，但分类表仍登记，避免兜底口径分叉）
            Map.entry(CALL_SUB_AGENT, ToolCategory.COLLABORATION),
            Map.entry(TERMINATE_SUB_AGENT, ToolCategory.COLLABORATION),
            Map.entry(PEEK_TEAMMATE_STATE, ToolCategory.COLLABORATION),
            Map.entry(SEND_MAIL_TO_AGENT, ToolCategory.COLLABORATION),
            // MCP 与工具检索
            Map.entry(SEARCH_TOOL, ToolCategory.MCP),
            Map.entry(LIST_MCP_TOOLS, ToolCategory.MCP),
            Map.entry(CALL_TOOL, ToolCategory.MCP),
            // 技能
            Map.entry(READ_SKILL, ToolCategory.SKILL),
            // 定时任务
            Map.entry(CREATE_SCHEDULED_TASK, ToolCategory.SCHEDULE),
            Map.entry(LIST_SCHEDULED_TASKS, ToolCategory.SCHEDULE),
            Map.entry(UPDATE_SCHEDULED_TASK, ToolCategory.SCHEDULE),
            Map.entry(DELETE_SCHEDULED_TASK, ToolCategory.SCHEDULE),
            // 上下文
            Map.entry(COMPACT_CONTEXT, ToolCategory.CONTEXT)
    );

    /**
     * 工具所属配置分组。未登记的工具（MCP 动态下发、框架新增）落到 {@link ToolCategory#OTHER}，
     * 工具仍在列表里，只是排最后 —— 兜底不隐藏任何能力。
     *
     * @param toolName 工具机器名，允许为空
     * @return 分组，永不为 {@code null}
     */
    default ToolCategory categoryOf(String toolName) {
        if (toolName == null) return ToolCategory.OTHER;
        return CATEGORY_BY_TOOL.getOrDefault(toolName.trim(), ToolCategory.OTHER);
    }

    /** 当前已注册的全部工具名 */
    Set<String> names();

    /**
     * 当前已注册的只读工具名。
     *
     * <p>只读档位只需「剔除写工具」，而不是把工具集替换成一份手写清单——后者会连同
     * {@link #CREATE_PLAN}、{@code require_choice} 这类无写副作用的工具一起丢掉。
     * 判定依据是工具自身的 {@code ToolDefinition#readOnly()}（{@code hasSideEffects = false}），与注册表保持同源。</p>
     */
    Set<String> readOnlyNames();

    /** 工具是否已注册 */
    default boolean contains(String toolName) {
        return toolName != null && names().contains(toolName.trim());
    }

    /**
     * 指挥者专属的协作工具集合：委派与终止子代理。
     *
     * <p>两者都不是「写工作区」的工具，而是协作控制面：只能在运行期按角色授予，Agent 自己配不了，
     * 工具目录里也不暴露 —— 判据只写在这一处，配置校验、目录列举、只读档豁免共用它。</p>
     */
    Set<String> COMMANDER_TOOLS = Set.of(CALL_SUB_AGENT, TERMINATE_SUB_AGENT);

    /** 是否为指挥者专属协作工具（见 {@link #COMMANDER_TOOLS}）。 */
    default boolean isCommanderTool(String toolName) {
        return toolName != null && COMMANDER_TOOLS.contains(toolName.trim());
    }
}
