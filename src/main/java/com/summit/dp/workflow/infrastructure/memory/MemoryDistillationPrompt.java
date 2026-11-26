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
 * <p>内置完整的 JSON 示例模板以提高无 thinking 压缩模型的序列化成功率；
 * 解析时容忍模型偶发带上的 Markdown 代码围栏，解析失败仅记日志并静默跳过。</p>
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
            1. 只记录从工具输出、文件变更或用户明确陈述中确认的客观事实与纠偏，严禁编造猜测或复述废话。
            2. 如果本轮没有值得跨轮保留的新知识（例如纯闲聊、简单问答、无新约定），请返回 {"skip": true}。
            3. work：记录本次在当前项目下的进度、改动要点、用户纠偏与待办/阻塞（无工作区时可置空）。
            4. projectWikis：仅沉淀模块职责、架构约束、踩坑经验、关键入口等稳定项目知识；优先复用输入中给出的已有 wikiName，确属新模块时才按「模块名.md」新建；无稳定项目知识时输出空数组 []。
            5. userMemories：仅沉淀跨项目通用的用户习惯、代码/流程偏好或显式纠偏（对照已给出的现有用户记忆，绝对不要重复记录）。
            6. 必须且只输出合法 JSON，不要附带额外解释或 Markdown 标题。
            7. 每条结论控制在一行、80 字以内，单次每类最多 5 条；宁少勿滥，宁可 skip 也不要凑数。

            JSON 输出模板示例：
            {
              "skip": false,
              "work": {
                "title": "修复记忆索引缓存并补充用户记忆写入",
                "facts": [
                  "MemoryWikiIndexCache 改为对比目录文件 size+mtime 指纹，变更后无需重启即刻生效",
                  "load_memory 支持 1 基 startLine/endLine 分段读取，超过 4500 字符自动附带续读提示"
                ],
                "corrections": [
                  "用户明确要求 wiki 与用户长期记忆的 token 上限必须保持一致（3000 token）"
                ],
                "pending": [
                  "补充端到端验证后即可归档"
                ]
              },
              "projectWikis": [
                {
                  "wikiName": "记忆系统.md",
                  "entries": [
                    "MemoryWikiIndexCache 已支持目录指纹实时刷新，write_wiki 写盘后会主动调用 invalidate。"
                  ]
                }
              ],
              "userMemories": [
                "修改记忆模块时优先把编排与协作类收敛到同一个 memory 包内"
              ]
            }
            """;

    private MemoryDistillationPrompt() {
    }

    public static String buildUserInput(String conversationText,
                                        List<String> editedFiles,
                                        String existingUserMemory,
                                        List<String> existingWikiNames,
                                        boolean hasProjectWorkspace) {
        StringBuilder input = new StringBuilder();
        input.append("## 本轮状态\n");
        input.append("是否绑定项目工作区：").append(hasProjectWorkspace ? "是" : "否（仅可沉淀 userMemories，work 置 null，projectWikis 置 []）").append("\n");
        if (editedFiles != null && !editedFiles.isEmpty()) {
            input.append("本轮已修改文件：\n");
            for (String file : editedFiles) {
                input.append("- ").append(file).append('\n');
            }
        } else {
            input.append("本轮已修改文件：无\n");
        }
        input.append("\n## 现有用户级长期记忆（请判重，勿重复输出）\n");
        input.append(existingUserMemory == null || existingUserMemory.isBlank() ? "（空）" : existingUserMemory.strip());
        if (hasProjectWorkspace) {
            input.append("\n\n## 当前项目已有 wiki 目录（优先复用已有文件名）\n");
            input.append(existingWikiNames == null || existingWikiNames.isEmpty()
                    ? "（暂无 wiki）"
                    : String.join("、", existingWikiNames));
        }
        input.append("\n\n## 对话与工具执行上下文\n");
        input.append(conversationText == null ? "" : conversationText);
        return input.toString();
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

    public record DistillationPayload(
            boolean skip,
            WorkEntry work,
            List<ProjectWikiEntry> projectWikis,
            List<String> userMemories) {
    }

    public record WorkEntry(
            String title,
            List<String> facts,
            List<String> corrections,
            List<String> pending) {
    }

    public record ProjectWikiEntry(
            String wikiName,
            List<String> entries) {
    }
}
