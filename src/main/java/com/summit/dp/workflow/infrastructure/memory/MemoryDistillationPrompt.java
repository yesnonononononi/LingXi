package com.summit.dp.workflow.infrastructure.memory;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.Optional;

/**
 * 旁路记忆沉淀提示词模板与容错 JSON 解析器。
 *
 * <p>旁路只负责两类产出：本轮工作记忆与跨项目用户长期记忆。项目模块 wiki 由主模型在对话中
 * 用 {@code write_wiki} 维护——主模型看得到完整正文与会话上下文，判重质量远高于旁路。</p>
 *
 * <p>输入侧给足「判断依据」：现有用户记忆全文与占用刻度、本轮真实改动的文件；
 * 内置完整的 JSON 示例模板以提高无 thinking 压缩模型的序列化成功率，
 * 解析时容忍模型偶发带上的 Markdown 代码围栏，解析失败仅记日志并静默跳过。</p>
 */
@Slf4j
public final class MemoryDistillationPrompt {

    private static final ObjectMapper JSON = JsonMapper.builder()
            // 小模型常多吐一个键（"reason"、"note"、"projectWikis"），宽容绑定才不至于让整份沉淀结果作废。
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    static final String SYSTEM_PROMPT = """
            你是后台记忆整理助手，负责从刚刚结束的对话上下文中，提取**客观已验证事实**与**用户明确纠偏/偏好**，
            并严格按照下方 JSON 结构输出，用于分别沉淀到工作记忆和跨项目用户长期记忆。

            判定规则：
            1. 只记录从工具输出、文件变更或用户明确陈述中确认的客观事实，禁止凭空推测。
            2. 没有值得跨轮保留的新知识（纯闲聊、简单问答、无新约定）就返回 {"skip": true}；宁 skip 不凑数。
            3. work：只记录本轮在当前项目下的关键进展、设计决策与真正未完的待办/阻塞（无工作区时可置 null）；禁止记录「已创建/修改/回读某文件、校验通过」等操作流水；本轮已闭环或将自动落盘的事项不得写入 pending。
            4. userMemories：开口先自问「换到一个完全不同的项目/技术栈，这条还成立吗」，答不出「成立」就不要写。
               凡是涉及具体类名、框架、接口形态、路径或本仓库约定的规则（例如「接口返回值用 Result 包装」）都属于项目知识，
               由主模型在对话中写进项目 wiki，这里一律不写。
               只写用户明确表达的跨项目长期习惯、代码/流程偏好或显式纠偏；一次性任务指令不算偏好；
               对照现有用户记忆判重；现有记忆剩余预算不足时，宁可少写或不写。
            5. 每条结论一行、80 字以内，单次每类最多 5 条。

            JSON 输出模板示例：
            {
              "skip": false,
              "work": {
                "title": "修复记忆索引缓存并补充用户记忆写入",
                "facts": ["MemoryWikiIndexCache 改为对比目录 size+mtime 指纹，变更后无需重启即刻生效"],
                "pending": []
              },
              "userMemories": [
                "所有项目统一使用中文注释与中文 Javadoc"
              ]
            }
            """;

    private MemoryDistillationPrompt() {
    }

    /**
     * 拼装本轮沉淀的用户侧输入。
     *
     * @param input 上下文快照
     * @return 完整 user 输入
     */
    public static String buildUserInput(DistillationInput input) {
        StringBuilder text = new StringBuilder();
        text.append("## 本轮状态\n");
        text.append("是否绑定项目工作区：").append(input.hasProjectWorkspace()
                ? "是" : "否（仅可沉淀 userMemories，work 置 null）").append('\n');
        if (input.editedFiles() == null || input.editedFiles().isEmpty()) {
            text.append("本轮已修改文件：无\n");
        } else {
            text.append("本轮已修改文件：\n");
            for (String file : input.editedFiles()) {
                text.append("- ").append(file).append('\n');
            }
        }
        UserMemorySnapshot memory = input.userMemory();
        text.append("\n## 现有用户级长期记忆（请判重，勿重复输出）\n");
        if (memory == null) {
            text.append("（空）\n");
        } else {
            text.append("占用：约 ").append(memory.tokens()).append(" / 上限 ").append(memory.maxTokens())
                    .append(" token，剩余 ").append(Math.max(0, memory.maxTokens() - memory.tokens())).append('\n');
            text.append(memory.content() == null || memory.content().isBlank() ? "（空）" : memory.content().strip());
        }
        text.append("\n\n## 对话与工具执行上下文\n");
        text.append(input.conversationText() == null ? "" : input.conversationText());
        return text.toString();
    }

    /** 容错解析模型输出的 JSON：自动剥除围栏与前后非 JSON 噪音。 */
    public static Optional<DistillationPayload> parse(String rawResponse) {
        if (rawResponse == null || rawResponse.isBlank()) {
            return Optional.empty();
        }
        String cleaned = stripFence(rawResponse.strip());
        int start = cleaned.indexOf('{');
        int end = cleaned.lastIndexOf('}');
        if (start < 0 || end <= start) {
            log.warn("旁路记忆沉淀响应不包含有效 JSON 对象，已忽略");
            return Optional.empty();
        }
        String jsonSlice = cleaned.substring(start, end + 1);
        try {
            DistillationPayload payload = JSON.readValue(jsonSlice, DistillationPayload.class);
            return Optional.ofNullable(payload);
        } catch (Exception error) {
            log.warn("旁路记忆沉淀 JSON 反序列化失败，已忽略: reason={}", error.getMessage());
            return Optional.empty();
        }
    }

    private static String stripFence(String text) {
        if (!text.startsWith("```")) {
            return text;
        }
        int firstNewline = text.indexOf('\n');
        String body = firstNewline >= 0 ? text.substring(firstNewline + 1) : text.substring(3);
        int lastFence = body.lastIndexOf("```");
        return lastFence >= 0 ? body.substring(0, lastFence).strip() : body.strip();
    }

    /** 本轮沉淀的输入快照。 */
    public record DistillationInput(String conversationText,
                                    List<String> editedFiles,
                                    UserMemorySnapshot userMemory,
                                    boolean hasProjectWorkspace) {
    }

    /** 现有用户级记忆的内容与预算刻度。 */
    public record UserMemorySnapshot(String content, int tokens, int maxTokens) {
    }

    /** 模型输出：{@code skip} 表示本轮无值得沉淀的新知识；未知字段（含旧版 projectWikis）由宽容绑定忽略。 */
    public record DistillationPayload(
            boolean skip,
            WorkEntry work,
            List<String> userMemories) {
    }

    public record WorkEntry(
            String title,
            List<String> facts,
            List<String> pending) {
    }
}
