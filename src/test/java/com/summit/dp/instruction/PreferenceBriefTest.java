package com.summit.dp.instruction;

import com.summit.dp.instruction.application.support.PreferenceBrief;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 偏好抽取口径：只收「这个人怎么说话」，不收开发规范。
 *
 * <p>抽错了不会报错，只会把一大堆工程约定喂给一次 40 字的预测，把口吻信号冲掉。</p>
 */
class PreferenceBriefTest {

    private static final String MEMORY = """
            # 用户长期开发规范与偏好

            ## 注释与语言
            - 统一使用中文注释与 Javadoc。
            * 禁止在代码块中写过程/迁移类工作流注释。

            ## 代码设计与反补丁开发
            - 严禁补丁式开发：修 Bug 时优先定位根因，在获得许可后重构。
            - 新建协作类必须有清晰独立的语义职责。

            ## 回复风格
            1. 称呼用户为科比，语气可以调侃但必须给出有用解答。

            ## 提交纪律
            - 一个 Bug 修复对应一次提交。
            """;

    @Test
    @DisplayName("只抽语言/称呼/风格类小节，工程规范与提交纪律不进偏好段")
    void onlyKeepsVoiceRelatedSections() {
        String brief = PreferenceBrief.extract(MEMORY);

        assertTrue(brief.contains("- 统一使用中文注释与 Javadoc。"), "「注释与语言」节属于说话口径，要抽");
        assertTrue(brief.contains("- 禁止在代码块中写过程/迁移类工作流注释。"),
                "去条目符号时要同时认 - 与 *，否则一半条目会漏");
        assertTrue(brief.contains("- 称呼用户为科比"), "有序列表也必须被剥掉序号");
        assertFalse(brief.contains("补丁式开发"), "开发规范对「猜下一句」没用，还抢字数");
        assertFalse(brief.contains("一次提交"), "提交纪律同理，不能整篇塞进来");
        assertFalse(brief.contains("#"), "标题行不要带进来，模型要看的是条目");
    }

    @Test
    @DisplayName("重复条目只出现一次，空行与超长条目按短条目口径处理")
    void deduplicatesAndKeepsItemsShort() {
        String memory = """
                ## 语言偏好
                - 中文
                - 中文

                - %s
                """.formatted("很长的一条偏好".repeat(40));

        String brief = PreferenceBrief.extract(memory);

        assertEquals(1, brief.lines().filter(line -> line.equals("- 中文")).count(), "同一条偏好重复写两遍没有额外信息");
        brief.lines().skip(1).forEach(line -> assertTrue(line.length() <= 85,
                "单条超过 80 字就截断，否则一条规范就能吃掉整段预算：" + line.length()));
        assertTrue(brief.lines().skip(1).anyMatch(line -> line.endsWith("……")), "截断必须有显式标记");
    }

    @Test
    @DisplayName("没有偏好类小节时返回空串，让上层整段省略")
    void returnsEmptyWhenNoPreferenceSection() {
        assertEquals("", PreferenceBrief.extract(""));
        assertEquals("", PreferenceBrief.extract(null));
        assertEquals("", PreferenceBrief.extract("## 提交纪律\n- 一次提交"), "全是工程规范时偏好段就该是空的");
    }
}
