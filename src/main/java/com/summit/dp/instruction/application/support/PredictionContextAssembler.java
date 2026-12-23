package com.summit.dp.instruction.application.support;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 把「本轮问答 + 最近几轮历史 + 本轮涉及的文件」装配成预测提示词与正文。
 *
 * <p><b>为什么不能只喂本轮两条消息</b>：用户下一句九成是对这条线的延续，
 * 「改吧」「继续」「那就用 B 方案」脱离历史就是天书；而 Agent 正文最有信息量的部分在结尾
 * （结论、待确认项、它自己提出的下一步），开头往往只是复述问题。所以这里按「头部定调 + 尾部定钩子」截取。</p>
 *
 * <p><b>为什么要有预算</b>：预测是空闲 5 秒后的一次同步短请求，塞满上下文只会变慢变贵还更糊涂。
 * 因此每段都有独立上限，总长超预算时按「先丢文件清单 → 再从最老的一轮开始丢历史 → 最后收缩本轮正文」
 * 的顺序降级，绝不把超长正文硬塞给模型。</p>
 *
 * <p>纯函数、无 Spring 依赖：装配口径是这套功能最容易出错也最需要演进的地方，
 * 必须能单独测、单独变异。</p>
 */
public final class PredictionContextAssembler {

    /** 正文总预算（字符）。最坏情况各段上限之和会超过它，降级逻辑因此是活的而不是摆设。 */
    private static final int MAX_CONTENT_CHARS = 4_500;
    /** 本轮用户消息上限：一轮里用户可能贴大段需求，超出部分对「下一句」没有指导意义。 */
    private static final int USER_MAX_CHARS = 1_500;
    /** 本轮 Agent 正文：头部定调、尾部定钩子。 */
    private static final int AGENT_HEAD_CHARS = 800;
    private static final int AGENT_TAIL_CHARS = 1_200;
    /** 历史轮数上限与每轮上限：再早的对话与更长的正文都在稀释信号。 */
    private static final int HISTORY_TURNS = 3;
    private static final int HISTORY_USER_MAX_CHARS = 300;
    private static final int HISTORY_AGENT_TAIL_CHARS = 300;
    /** 涉及文件最多列几个：只取去重后的前若干个，它是辅助线索不是清单正文。 */
    private static final int MAX_FILES = 8;
    /** 建议正文长度上限（写进提示词）：这条建议显示在输入框占位符里，太长会被截断。 */
    private static final int MAX_INSTRUCTION_CHARS = 40;

    /** 文件引用：Agent 正文里出现的路径。只认常见源码/文档后缀，避免把域名、版本号当文件。 */
    private static final Pattern FILE_REFERENCE = Pattern.compile(
            "[:A-Za-z0-9_\\-./\\\\]+\\.(?:java|kt|ts|tsx|vue|js|cjs|mjs|py|sql|md|json|ya?ml|xml|gradle|properties|html|css|scss)");

    private static final String OMITTED_MARKER = "\n... (middle omitted) ...\n";

    private PredictionContextAssembler() {
    }

    /** 装配所需的事实：本轮问答 + 更早的几轮（新 → 旧）。 */
    public record PredictionContextInput(String userText, String agentText, List<PriorTurn> priorTurns) {
    }

    /** 历史里的一轮：用户原话 + Agent 正文（由调用方从消息行解析出来）。 */
    public record PriorTurn(String userText, String agentText) {
    }

    /** 装配结果；{@code segments} 只用于日志，便于回看这次到底喂进了什么。 */
    public record PredictionContext(String systemPrompt, String content, List<String> segments) {
    }

    private record Segment(String title, String body) {
        private int length() {
            // 与 render 的成品长度口径一致：标题、正文与两处换行都算。
            return title.length() + body.length() + 4;
        }
    }

    /**
     * 装配提示词与正文。
     *
     * @param input 本轮问答与历史轮次；{@code priorTurns} 允许为空（新会话的第一轮）
     */
    public static PredictionContext assemble(PredictionContextInput input) {
        List<Segment> segments = new ArrayList<>();
        segments.add(new Segment("Current Turn User Message", clipHead(input.userText(), USER_MAX_CHARS)));

        String files = fileList(input.agentText());
        List<PriorTurn> history = usableHistory(input.priorTurns());
        int historyCount = Math.min(history.size(), HISTORY_TURNS);

        String agent = headTail(input.agentText(), AGENT_HEAD_CHARS, AGENT_TAIL_CHARS);
        segments.add(new Segment("Current Turn Agent Reply", agent));
        Segment filesSegment = files.isEmpty() ? null : new Segment("Files Mentioned This Turn", files);
        Segment historySegment = historyBlock(history, historyCount);
        if (filesSegment != null) {
            segments.add(filesSegment);
        }
        if (historySegment != null) {
            segments.add(historySegment);
        }

        // 降级顺序即优先级倒序：文件清单是辅助线索，历史轮次次之，本轮正文不可丢。
        if (totalLength(segments) > MAX_CONTENT_CHARS && filesSegment != null) {
            segments.remove(filesSegment);
        }
        while (historyCount > 0 && totalLength(segments) > MAX_CONTENT_CHARS) {
            historyCount--;
            segments.removeIf(segment -> segment.title().equals("Conversation History"));
            Segment rebuilt = historyBlock(history, historyCount);
            if (rebuilt != null) {
                segments.add(rebuilt);
            }
        }
        if (totalLength(segments) > MAX_CONTENT_CHARS) {
            // 到这一步只剩本轮正文可能超长：把头部收掉，保住结尾的结论与待确认项。
            for (int index = 0; index < segments.size(); index++) {
                if (segments.get(index).title().equals("Current Turn Agent Reply")) {
                    segments.set(index, new Segment("Current Turn Agent Reply", clipTail(agent, AGENT_TAIL_CHARS)));
                }
            }
        }

        return new PredictionContext(systemPrompt(), render(segments),
                segments.stream().map(Segment::title).toList());
    }

    /** 提示词：写法要求沿用「祈使式需求」口径，另外补上长度与「Agent 在征询」的处置方式。 */
    private static String systemPrompt() {
        return """
                You predict what the user will say next to the Agent. The user message is the previous turn's request and the Agent reply is the previous turn's response;
                if conversation history is provided, those are earlier turns in the same session to show where the thread is heading.

                Guidelines:
                1. Write directly in the user's voice as an imperative request (verb-object style), e.g., "Add a reminder to run compact before version upgrades in the script".
                2. Never ask for permission or opinion: avoid phrasing like "Should we...", "Do we need...", "Can we...", "What do you think...", or "How about...".
                3. Do not speak on behalf of the Agent, explain reasoning, or add numbering, quotes, or code fences.
                4. Match the user's original language and style, outputting only this single instruction; output an empty string if uncertain.
                5. Keep length within %d characters: this suggestion is displayed in the input placeholder and longer text will be truncated.
                6. If the Agent reply ends by asking whether to proceed or apply changes, the user will likely confirm (e.g., "Yes", "Go ahead", "Continue"); prioritize predicting that direction.
                7. Do not repeat what the user already said or restate the Agent's conclusions—state only the single next action the user wants.
                """.formatted(MAX_INSTRUCTION_CHARS);
    }

    /** 只留最近若干轮里「问答都齐全」的那些：缺一边的历史只会让模型猜错走向。 */
    private static List<PriorTurn> usableHistory(List<PriorTurn> priorTurns) {
        if (priorTurns == null || priorTurns.isEmpty()) {
            return List.of();
        }
        List<PriorTurn> usable = new ArrayList<>();
        for (PriorTurn turn : priorTurns) {
            if (turn == null || isBlank(turn.userText()) || isBlank(turn.agentText())) {
                continue;
            }
            usable.add(turn);
        }
        return usable;
    }

    /** 历史块按时间正序渲染（早 → 晚），最多取最新的 {@code count} 轮。 */
    private static Segment historyBlock(List<PriorTurn> history, int count) {
        int limit = Math.min(count, history.size());
        if (limit <= 0) {
            return null;
        }
        StringBuilder body = new StringBuilder();
        // history 是「新 → 旧」，从尾部往前取才是时间正序。
        for (int index = limit - 1; index >= 0; index--) {
            PriorTurn turn = history.get(index);
            body.append("User: ").append(clipHead(turn.userText(), HISTORY_USER_MAX_CHARS)).append('\n')
                    .append("Agent: ").append(clipTail(turn.agentText(), HISTORY_AGENT_TAIL_CHARS)).append('\n');
        }
        return new Segment("Conversation History", body.toString().strip());
    }

    /** Agent 正文里点到的文件名去重后按出现顺序排出；命中不到就返回空串（该段整段省略）。 */
    public static String fileList(String agentText) {
        if (isBlank(agentText)) {
            return "";
        }
        Set<String> files = new LinkedHashSet<>();
        Matcher matcher = FILE_REFERENCE.matcher(agentText);
        while (matcher.find() && files.size() < MAX_FILES) {
            files.add(matcher.group().replace('\\', '/'));
        }
        return String.join(", ", files);
    }

    /** 头部截断：超长只留开头并显式标注，避免模型把半句话当成完整结论。 */
    static String clipHead(String text, int maxChars) {
        if (isBlank(text)) {
            return "";
        }
        String trimmed = text.strip();
        return trimmed.length() <= maxChars ? trimmed : trimmed.substring(0, maxChars) + "...";
    }

    /** 尾部截断：结论、待确认项、它自己提出的下一步都在结尾，这一段必须留尾不留头。 */
    static String clipTail(String text, int maxChars) {
        if (isBlank(text)) {
            return "";
        }
        String trimmed = text.strip();
        return trimmed.length() <= maxChars ? trimmed : "..." + trimmed.substring(trimmed.length() - maxChars);
    }

    private static String headTail(String text, int headChars, int tailChars) {
        if (isBlank(text)) {
            return "";
        }
        String trimmed = text.strip();
        if (trimmed.length() <= headChars + tailChars) {
            return trimmed;
        }
        return trimmed.substring(0, headChars) + OMITTED_MARKER + trimmed.substring(trimmed.length() - tailChars);
    }

    private static int totalLength(List<Segment> segments) {
        int total = 0;
        for (Segment segment : segments) {
            total += segment.length();
        }
        return total;
    }

    private static String render(List<Segment> segments) {
        StringBuilder content = new StringBuilder();
        for (Segment segment : segments) {
            content.append("[").append(segment.title()).append("]\n")
                    .append(segment.body()).append("\n\n");
        }
        return content.toString().strip();
    }

    private static boolean isBlank(String text) {
        return text == null || text.isBlank();
    }

    /** 供日志与测试引用：当前装配预算（字符）。 */
    public static int contentBudget() {
        return MAX_CONTENT_CHARS;
    }

    /** 供调用方取数：历史最多回看几轮。取数与装配必须同一个口径，否则多查或少查都是白干。 */
    public static int historyTurns() {
        return HISTORY_TURNS;
    }
}
