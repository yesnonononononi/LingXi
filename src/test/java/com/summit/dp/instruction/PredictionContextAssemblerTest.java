package com.summit.dp.instruction;

import com.summit.dp.instruction.application.support.PredictionContextAssembler;
import com.summit.dp.instruction.application.support.PredictionContextAssembler.PriorTurn;
import com.summit.dp.instruction.application.support.PredictionContextAssembler.PredictionContext;
import com.summit.dp.instruction.application.support.PredictionContextAssembler.PredictionContextInput;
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
                "把指令预测接上", "已经接好了，改动见 PredictionContextAssembler.java", List.of(), ""));

        assertTrue(context.content().startsWith("【本轮用户消息】"), "本轮提问必须排在第一段");
        assertTrue(context.content().contains("【本轮 Agent 回复】"));
        assertEquals(List.of("本轮用户消息", "本轮 Agent 回复", "本轮涉及的文件"), context.segments());
    }

    @Test
    @DisplayName("Agent 正文取头又取尾：中间省略，结论与待确认项必须保住")
    void agentTextKeepsBothEnds() {
        String agentText = "开头结论" + "填".repeat(4_000) + "结尾待确认";

        PredictionContext context = PredictionContextAssembler.assemble(
                new PredictionContextInput("提问", agentText, List.of(), ""));

        assertTrue(context.content().contains("开头结论"), "头部定调部分要留");
        assertTrue(context.content().contains("结尾待确认"), "结尾的结论与待确认项才是最强信号，绝不能截掉");
        assertTrue(context.content().contains("中间省略"), "省略必须有显式标记，别让模型把半句话当结论");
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

        assertEquals("a/A.java、b.ts、c.ts、d.ts、e.ts、f.ts、g.ts、h.ts", files,
                "重复出现的同名文件只保留一次，且最多 8 个（i.ts 被上限挡掉）");
    }

    @Test
    @DisplayName("历史按时间正序渲染（早 → 晚），最多回看三轮")
    void historyIsRenderedOldestFirst() {
        PredictionContext context = PredictionContextAssembler.assemble(new PredictionContextInput(
                "本轮提问", "本轮回答",
                // 仓储给的是「新 → 旧」
                List.of(new PriorTurn("最近问题丙", "最近回答"), new PriorTurn("中间问题乙", "中间回答"),
                        new PriorTurn("最早问题甲", "最早回答"), new PriorTurn("更早的丁", "更早的回答")),
                ""));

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
                List.of(new PriorTurn("只有提问", "  "), new PriorTurn("有问有答", "有回答")), ""));

        assertFalse(context.content().contains("只有提问"), "缺 Agent 正文的历史只会让模型猜错走向");
        assertTrue(context.content().contains("有问有答"));
    }

    @Test
    @DisplayName("有偏好短条目就渲染成末段，没有则整段省略")
    void preferenceIsRenderedAsLastSegmentOrOmitted() {
        PredictionContext withPreference = PredictionContextAssembler.assemble(new PredictionContextInput(
                "本轮提问", "本轮回答", List.of(), "- 用中文注释\n- 称呼用户为科比"));

        assertTrue(withPreference.content().contains("【用户偏好】"));
        assertTrue(withPreference.content().contains("- 称呼用户为科比"));
        assertEquals("用户偏好", withPreference.segments().get(withPreference.segments().size() - 1),
                "偏好是「怎么写这句话」的约束，要贴着输出指令放在最后");

        PredictionContext without = PredictionContextAssembler.assemble(
                new PredictionContextInput("本轮提问", "本轮回答", List.of(), "   "));
        assertFalse(without.segments().contains("用户偏好"), "没有偏好就别留一个空标题占字数");
        assertFalse(without.content().contains("用户偏好"));
    }

    @Test
    @DisplayName("超预算时先丢文件清单，再按轮丢历史；偏好与本轮正文都留着")
    void oversizedInputDropsFileListBeforeHistory() {
        PredictionContext context = PredictionContextAssembler.assemble(new PredictionContextInput(
                "最新需求" + "需".repeat(1_500),
                "结论开头" + "填".repeat(4_000) + "结论结尾，改动见 A.java 与 B.ts",
                List.of(new PriorTurn("最近问题丙" + "问".repeat(300), "答".repeat(300)),
                        new PriorTurn("中间问题乙" + "问".repeat(300), "答".repeat(300)),
                        new PriorTurn("最早问题甲" + "问".repeat(300), "答".repeat(300))),
                "- 称呼用户为科比"));

        assertFalse(context.segments().contains("本轮涉及的文件"),
                "文件清单是辅助线索，超预算时第一个让位");
        assertTrue(context.content().contains("结论结尾"), "本轮 Agent 正文的结尾绝不能被挤掉");
        assertTrue(context.content().contains("最新需求"), "本轮提问绝不能被挤掉");
        assertTrue(context.content().contains("称呼用户为科比"), "偏好是最便宜也最稳定的信号，挤掉它换不回多少字数");
        assertFalse(context.content().contains("最早问题甲"), "历史是最老先丢");
    }

    @Test
    @DisplayName("没有文件段时按轮丢弃历史，较新的那轮留着")
    void historyIsTrimmedFromTheOldestEnd() {
        PredictionContext context = PredictionContextAssembler.assemble(new PredictionContextInput(
                "最新需求" + "需".repeat(1_500),
                "结论开头" + "填".repeat(4_000) + "结论结尾",
                List.of(new PriorTurn("最近问题丙" + "问".repeat(300), "答".repeat(300)),
                        new PriorTurn("中间问题乙" + "问".repeat(300), "答".repeat(300)),
                        new PriorTurn("最早问题甲" + "问".repeat(300), "答".repeat(300))),
                ""));

        assertEquals(List.of("本轮用户消息", "本轮 Agent 回复", "历史对话"), context.segments(),
                "历史要按轮逐条丢，不能因为超长就整段砍掉");
        assertTrue(context.content().contains("最近问题丙"), "较新的历史要留着");
        assertFalse(context.content().contains("中间问题乙"), "先丢更老的那些");
        assertFalse(context.content().contains("最早问题甲"), "最先丢的是最老的那一轮");
    }

    @Test
    @DisplayName("提示词写清长度上限与征询处置，并保留「祈使式需求」口径")
    void systemPromptCarriesWritingRules() {
        PredictionContext context = PredictionContextAssembler.assemble(
                new PredictionContextInput("提问", "回答", List.of(), ""));

        String prompt = context.systemPrompt();
        assertTrue(prompt.contains("40"), "必须给出硬性的长度上限，否则占位符里会被截断");
        assertTrue(prompt.contains("要不要") && prompt.contains("是否需要"), "禁止征询句式的要求不能丢");
        assertTrue(prompt.contains("直接下要求"), "必须仍要求写成用户直接下达的需求");
        assertTrue(prompt.contains("继续"), "要说明 Agent 征询时用户大概率会回「继续/改吧」这类确认");
        assertTrue(prompt.contains("用户偏好"), "给了偏好段就必须在提示词里说明它是硬约束，否则等于白给");
    }
}
