package com.summit.dp.workflow.infrastructure.memory;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.json.JsonMapper;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

/**
 * 旁路记忆沉淀提示词模板与容错 JSON 解析器。
 *
 * <p>输入侧给足「判断依据」：现有用户记忆全文与占用刻度、项目 wiki 的篇名与小节标题、本轮真实改动的文件；
 * 输出侧要求每条结论带 {@code evidence} 来源，指不出来源的条目不落盘 —— 这是唯一能机器拦截硬凑的闸门。</p>
 */
@Slf4j
public final class MemoryDistillationPrompt {

    private static final ObjectMapper JSON = JsonMapper.builder()
            // 小模型常多吐一个键（"reason"、"note"），宽容绑定才不至于让整份沉淀结果作废。
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    static final String SYSTEM_PROMPT = """
            你是后台记忆整理助手，负责从刚刚结束的对话上下文中，提取**客观已验证事实**与**用户明确纠偏/偏好**，
            并严格按照下方 JSON 结构输出，用于分别沉淀到工作记忆、项目模块 wiki 和跨项目用户长期记忆。

            判定规则：
            1. 每条结论都必须写清来源：具体文件路径、工具名，或用户原话片段。指不出来源就不要写。
            2. 没有值得跨轮保留的新知识（纯闲聊、简单问答、无新约定）就返回 {"skip": true}；宁 skip 不凑数。
            3. work：记录本次在当前项目下的进度、改动要点、用户纠偏与待办/阻塞（无工作区时可置 null）。
            4. projectWikis：只写「现有 wiki 大纲」里看不到的稳定知识（模块职责、架构约束、踩坑、关键入口）；
               优先追加到已有 wikiName，别把同一主题拆成多篇；确需新建时本次最多新建 1 篇。
            5. userMemories：只写跨项目通用的用户习惯、代码/流程偏好或显式纠偏，并对照现有用户记忆判重；
               现有记忆剩余预算不足时，宁可少写或不写。
            6. 每条结论一行、80 字以内，单次每类最多 5 条。
            7. 每条都必须带 evidence 字段；evidence 为空或纯属推测的条目会被直接丢弃。

            JSON 输出模板示例：
            {
              "skip": false,
              "work": {
                "title": "修复记忆索引缓存并补充用户记忆写入",
                "facts": [
                  {
                    "text": "MemoryWikiIndexCache 改为对比目录 size+mtime 指纹，变更后无需重启即刻生效",
                    "evidence": "src/MemoryWikiIndexCache.java 的 load 实现"
                  }
                ],
                "corrections": [
                  {
                    "text": "wiki 与用户长期记忆的 token 上限必须保持一致（3000）",
                    "evidence": "用户原话：两个上限要一致，别一个 3000 一个 15000"
                  }
                ],
                "pending": []
              },
              "projectWikis": [
                {
                  "wikiName": "记忆系统.md",
                  "entries": [
                    {
                      "text": "write_wiki 写盘后会主动调用 invalidate，新增篇目立即可见",
                      "evidence": "src/MemoryWikiWriter.java 落盘分支"
                    }
                  ]
                }
              ],
              "userMemories": [
                {
                  "text": "改记忆模块时把编排类收敛到同一个 memory 包",
                  "evidence": "用户原话：编排类别散在各处"
                }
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
                ? "是" : "否（仅可沉淀 userMemories，work 置 null，projectWikis 置 []）").append('\n');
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
        if (input.hasProjectWorkspace()) {
            text.append("\n\n## 当前项目已有 wiki 大纲（篇名 + 小节标题；优先复用已有篇目）\n");
            text.append(input.wikiOutline() == null || input.wikiOutline().isEmpty()
                    ? "（暂无 wiki）" : String.join("\n", input.wikiOutline()));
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
                                    List<String> wikiOutline,
                                    boolean hasProjectWorkspace) {
    }

    /** 现有用户级记忆的内容与预算刻度。 */
    public record UserMemorySnapshot(String content, int tokens, int maxTokens) {
    }

    public record DistillationPayload(
            boolean skip,
            WorkEntry work,
            List<ProjectWikiEntry> projectWikis,
            List<DistilledItem> userMemories) {
    }

    public record WorkEntry(
            String title,
            List<DistilledItem> facts,
            List<DistilledItem> corrections,
            List<DistilledItem> pending) {
    }

    public record ProjectWikiEntry(String wikiName, List<DistilledItem> entries) {
    }

    /**
     * 一条待沉淀结论：正文 + 来源。
     *
     * <p>{@code evidence} 为空表示模型说不出出处，落盘时整条丢弃，避免把上下文里的噪音硬凑成记忆。</p>
     */
    @JsonDeserialize(using = DistilledItem.Deserializer.class)
    public record DistilledItem(String text, String evidence) {

        /** 正文与来源都非空才允许落盘。 */
        public boolean grounded() {
            return text != null && !text.isBlank() && evidence != null && !evidence.isBlank();
        }

        /** 兼容两种形态：{@code {"text":…,"evidence":…}} 或裸字符串（裸字符串缺来源，会被丢弃）。 */
        static final class Deserializer extends JsonDeserializer<DistilledItem> {
            @Override
            public DistilledItem deserialize(JsonParser parser, DeserializationContext context) throws IOException {
                JsonNode node = parser.readValueAsTree();
                if (node.isTextual()) {
                    return new DistilledItem(node.asText(), null);
                }
                if (!node.isObject()) {
                    return new DistilledItem(null, null);
                }
                String text = firstText(node, "text", "content", "item");
                String evidence = firstText(node, "evidence", "source", "reason");
                return new DistilledItem(text, evidence);
            }

            private String firstText(JsonNode node, String... fields) {
                for (String field : fields) {
                    JsonNode value = node.get(field);
                    if (value != null && value.isValueNode() && !value.isNull()) {
                        return value.asText();
                    }
                }
                return null;
            }
        }
    }
}
