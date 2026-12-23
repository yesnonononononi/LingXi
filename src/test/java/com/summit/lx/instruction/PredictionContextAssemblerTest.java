package com.summit.lx.instruction;

import com.summit.lx.instruction.application.support.PredictionContextAssembler;
import com.summit.lx.instruction.application.support.PredictionContextAssembler.PredictionContext;
import com.summit.lx.instruction.application.support.PredictionContextAssembler.PredictionContextInput;
import com.summit.lx.instruction.application.support.PredictionContextAssembler.PriorTurn;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 上下文装配口径：喂什么、怎么截、超预算先丢谁。
 *
 * <p>这些规则直接决定预测质量，却完全不体现在「功能能不能跑」上 ——
 * 装配跑歪了，接口照样 200，只是越来越不准。所以逐条钉住。</p>
 */
class PredictionContextAssemblerTest {

    @Test
    @DisplayName("三段都渲染成带标题的块，本轮问答在最前")
    void rendersSegmentsWithTitles() {
        PredictionContext context = PredictionContextAssembler.assemble(new PredictionContextInput(
                "把指令预测接上", "已经接好了，改动见 PredictionContextAssembler.java", List.of()));

        assertTrue(context.content().startsWith("[Current Turn User Message]"), "本轮提问必须排在第一段");
        assertTrue(context.content().contains("[Current Turn Agent Reply]"));
        assertEquals(List.of("Current Turn User Message", "Current Turn Agent Reply", "Files Mentioned This Turn"), context.segments());
    }

    @Test
    @DisplayName("Agent 正文取头又取尾：中间省略，结论与待确认项必须保住")
    void agentTextKeepsBothEnds() {
        String agentText = "开头结论" + "填".repeat(4_000) + "结尾待确认";

        PredictionContext context = PredictionContextAssembler.assemble(
                new PredictionContextInput("提问", agentText, List.of()));

        assertTrue(context.content().contains("开头结论"), "头部定调部分要留");
        assertTrue(context.content().contains("结尾待确认"), "结尾的结论与待确认项才是最强信号，绝不能截掉");
        assertTrue(context.content().contains("middle omitted"), "省略必须有显式标记，别让模型把半句话当结论");
        assertTrue(context.content().length() < agentText.length(), "确实做了截断，而不是原样塞进去");
    }

    @Test
    @DisplayName("涉及文件：反斜杠归一、按出现顺序去重、最多 8 个")
    void fileListIsNormalizedDeduplicatedAndCapped() {
        assertEquals("D:/repo/A.java",
                PredictionContextAssembler.fileList("改了 D:\\repo\\A.java 就这些"),
                "路径反斜杠要归一成斜杠，否则同一文件会被当成两个");

        String files = PredictionContextAssembler.fileList(
                "改了 a/A.java 和 a/A.java，再看 b.ts c.ts d.ts e.ts f.ts g.ts h.ts i.ts");

        assertEquals("a/A.java, b.ts, c.ts, d.ts, e.ts, f.ts, g.ts, h.ts", files,
                "重复出现的同名文件只保留一次，且最多 8 个（i.ts 被上限挡掉）");
    }

    @Test
    @DisplayName("历史按时间正序渲染（早 → 晚），最多回看三轮")
    void historyIsRenderedOldestFirst() {
        PredictionContext context = PredictionContextAssembler.assemble(new PredictionContextInput(
                "本轮提问", "本轮回答",
                // 仓储给的是「新 → 旧」
                List.of(new PriorTurn("最近问题丙", "最近回答"), new PriorTurn("中间问题乙", "中间回答"),
                        new PriorTurn("最早问题甲", "最早回答"), new PriorTurn("更早的丁", "更早的回答"))));

        int oldest = context.content().indexOf("最早问题甲");
        int newest = context.content().indexOf("最近问题丙");
        assertTrue(oldest > 0 && newest > 0, "两轮历史都应在正文里");
        assertTrue(oldest < newest, "历史必须按时间正序，倒着放会让模型把因果读反");
        assertFalse(context.content().contains("更早的丁"), "最多只回看三轮，第四轮要丢掉");
    }

    @Test
    @DisplayName("问答缺一半的历史轮次直接跳过，不塞半条上下文")
    void incompleteHistoryIsSkipped() {
        PredictionContext context = PredictionContextAssembler.assemble(new PredictionContextInput(
                "本轮提问", "本轮回答",
                List.of(new PriorTurn("只有提问", "  "), new PriorTurn("有问有答", "有回答"))));

        assertFalse(context.content().contains("只有提问"), "缺 Agent 正文的历史只会让模型猜错走向");
        assertTrue(context.content().contains("有问有答"));
    }

    @Test
    @DisplayName("超预算时先丢文件清单，再按轮丢历史；本轮提问与正文永不丢")
    void oversizedInputDropsFileListBeforeHistory() {
        PredictionContext context = PredictionContextAssembler.assemble(new PredictionContextInput(
                "最新需求" + "需".repeat(1_500),
                "结论开头" + "填".repeat(4_000) + "结论结尾，改动见 A.java 与 B.ts",
                List.of(new PriorTurn("最近问题丙" + "问".repeat(300), "答".repeat(300)),
                        new PriorTurn("中间问题乙" + "问".repeat(300), "答".repeat(300)),
                        new PriorTurn("最早问题甲" + "问".repeat(300), "答".repeat(300)))));

        assertFalse(context.segments().contains("Files Mentioned This Turn"),
                "文件清单是辅助线索，超预算时第一个让位");
        assertTrue(context.content().contains("结论结尾"), "本轮 Agent 正文的结尾绝不能被挤掉");
        assertTrue(context.content().contains("最新需求"), "本轮提问绝不能被挤掉");
        assertFalse(context.content().contains("最早问题甲"), "历史是最老先丢");
        assertTrue(context.content().length() <= PredictionContextAssembler.contentBudget() + 50,
                "降级后必须真的收进预算，实际长度=" + context.content().length());
    }

    @Test
    @DisplayName("没有文件段时按轮丢弃历史，较新的那轮留着")
    void historyIsTrimmedFromTheOldestEnd() {
        PredictionContext context = PredictionContextAssembler.assemble(new PredictionContextInput(
                "最新需求" + "需".repeat(1_500),
                "结论开头" + "填".repeat(4_000) + "结论结尾",
                List.of(new PriorTurn("最近问题丙" + "问".repeat(300), "答".repeat(300)),
                        new PriorTurn("中间问题乙" + "问".repeat(300), "答".repeat(300)),
                        new PriorTurn("最早问题甲" + "问".repeat(300), "答".repeat(300)))));

        assertEquals(List.of("Current Turn User Message", "Current Turn Agent Reply", "Conversation History"), context.segments(),
                "历史要按轮逐条丢，不能因为超长就整段砍掉");
        assertTrue(context.content().contains("最近问题丙"), "较新的历史要留着");
        assertFalse(context.content().contains("中间问题乙"), "先丢更老的那些");
        assertFalse(context.content().contains("最早问题甲"), "最先丢的是最老的那一轮");
    }

    @Test
    @DisplayName("提示词写清长度上限与征询处置，并保留「祈使式需求」口径")
    void systemPromptCarriesWritingRules() {
        PredictionContext context = PredictionContextAssembler.assemble(
                new PredictionContextInput("提问", "回答", List.of()));

        String prompt = context.systemPrompt();
        assertTrue(prompt.contains("40"), "必须给出硬性的长度上限，否则占位符里会被截断");
        assertTrue(prompt.contains("Should we...") && prompt.contains("Do we need..."), "禁止征询句式的要求不能丢");
        assertTrue(prompt.contains("imperative request"), "必须仍要求写成用户直接下达的需求");
        assertTrue(prompt.contains("Continue"), "要说明 Agent 征询时用户大概率会回「继续/改吧」这类确认");
    }
}
