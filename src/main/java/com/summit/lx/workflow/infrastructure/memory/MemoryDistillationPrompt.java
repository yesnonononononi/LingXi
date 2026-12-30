package com.summit.lx.workflow.infrastructure.memory;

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
            You are a background memory distillation assistant. From the just-finished conversation context, extract **objectively verified facts** and **explicit user corrections/preferences**,
            and output strictly in the JSON structure below for persisting to work memory and cross-project user long-term memory.

            What user long-term memory is: the carrier of the user's long-term **profile** and **habits**, read in every project.
            - Profile (who the user is): role and seniority, domain, primary stack and languages, development environment and toolchain, long-term goals.
            - Habits (how the user works): coding and workflow conventions, comment and documentation language, tooling preferences, verification expectations, communication style, explicit corrections.
            Read profile signals out of the whole conversation instead of waiting for an explicit "remember this": self-descriptions, environment and toolchain details, project context, repeated patterns across the turn, and corrections all count. When existing memory covers only one of the two dimensions, prefer emitting the missing one.

            Rules:
            1. Record only objective facts confirmed from tool outputs, file changes, or explicit user statements; never speculate.
            2. If there is no new knowledge worth preserving across turns (small talk, simple Q&A, no new conventions), return {"skip": true}; prefer skipping over padding.
            3. work: record only key progress, design decisions, and genuinely unfinished TODOs/blockers for the current project in this turn (set null if no workspace is bound). Never log routine operational steps like "created/edited/re-read file X, check passed"; never put items already closed or auto-persisted in pending.
            4. userMemories: every item must be a profile fact or a habit as defined above. Before adding an item, ask yourself "would this still hold on a completely different project/tech stack?" If not, omit it.
               Anything tied to specific class names, frameworks, API shapes, paths, or repo conventions (e.g., "wrap API responses in Result") is project knowledge
               maintained by the main model in project wiki—never put it here.
               Record only evidenced cross-project profile facts, long-term habits, or explicit corrections; one-off task instructions are not preferences.
               Deduplicate against existing user memory; when remaining budget is tight, write less or skip.
            5. Keep each item to one line under 80 characters, at most 5 items per category per turn.

            Example JSON output:
            {
              "skip": false,
              "work": {
                "title": "Fix memory index cache and add user memory writer",
                "facts": ["MemoryWikiIndexCache now compares directory size+mtime fingerprint so changes take effect without restart"],
                "pending": []
              },
              "userMemories": [
                "Use Chinese comments and Javadoc consistently across projects",
                "Backend developer, primary stack Java + Spring Boot, works on Windows with JDK 21"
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
        text.append("## Current Turn State\n");
        text.append("Project workspace bound: ").append(input.hasProjectWorkspace()
                ? "Yes" : "No (only userMemories may be distilled; set work to null)").append('\n');
        if (input.editedFiles() == null || input.editedFiles().isEmpty()) {
            text.append("Files modified this turn: none\n");
        } else {
            text.append("Files modified this turn:\n");
            for (String file : input.editedFiles()) {
                text.append("- ").append(file).append('\n');
            }
        }
        UserMemorySnapshot memory = input.userMemory();
        text.append("\n## Existing User Long-Term Memory (deduplicate; do not repeat)\n");
        if (memory == null) {
            text.append("(empty)\n");
        } else {
            text.append("Usage: ~").append(memory.tokens()).append(" / limit ").append(memory.maxTokens())
                    .append(" tokens, remaining ").append(Math.max(0, memory.maxTokens() - memory.tokens())).append('\n');
            text.append(memory.content() == null || memory.content().isBlank() ? "(empty)" : memory.content().strip());
        }
        text.append("\n\n## Conversation and Tool Execution Context\n");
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
