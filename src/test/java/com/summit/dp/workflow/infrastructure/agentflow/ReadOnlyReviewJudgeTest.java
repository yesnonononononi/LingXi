package com.summit.dp.workflow.infrastructure.agentflow;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.conf.TextModelConfig;
import com.summit.core.conversation.api.ChatResponseEntity;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.dp.model.application.service.ModelService;
import com.summit.dp.model.application.service.SingleTurnChat;
import com.summit.dp.user_configs.application.service.SettingsProvider;
import com.summit.dp.user_configs.application.vo.BypassSettings;
import com.summit.dp.user_configs.application.vo.SettingsView;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 只读裁判「说没做到」和「裁判自己没判成」必须分得开。
 *
 * <p>业务不通过要送进失败分支让上游返工；裁判故障若被当成业务不通过，一个已经做好的节点会被退回重写，
 * 越修越坏。这里钉住两类判据的分界。</p>
 */
class ReadOnlyReviewJudgeTest {

    private static final ReviewRequest REQUEST = new ReviewRequest(
            "补齐单测并跑通", "失败分支：返工", "已补齐", "改动文件: A.java；命令 mvn test 退出码 0", null);

    @Test
    @DisplayName("没有可用模型：判故障，不是业务不通过")
    void noModelIsFault() {
        ReadOnlyReviewJudge judge = judge(Optional.empty(), modelService(), chat("{'passed': true}"));

        ReviewVerdict verdict = judge.judge(REQUEST);

        assertTrue(verdict.judgeFault());
        assertFalse(verdict.passed(), "裁判故障绝不能放行成通过");
    }

    @Test
    @DisplayName("旁路模型未配置时回落到节点模型；两处都没有才判故障")
    void fallsBackToNodeModel() {
        ReviewRequest withNodeModel = new ReviewRequest("准则", null, "产出", "证据", 9L);
        ReadOnlyReviewJudge judge = judge(Optional.of(SettingsView.builder().build()),
                modelService(), chat("{\"passed\": true}"));

        assertTrue(judge.judge(withNodeModel).passed(), "回落模型存在时应当正常给出结论");
        assertTrue(judge.judge(REQUEST).judgeFault(), "节点也没绑模型时才是故障");
    }

    @Test
    @DisplayName("调用抛错、正文没有结论：都是裁判故障")
    void callFailureAndMissingVerdictAreFaults() {
        ReadOnlyReviewJudge callFails = judge(bypass(), throwingModelService(), chat("{}"));
        assertTrue(callFails.judge(REQUEST).judgeFault(), "调用失败是裁判自己没判成");

        assertTrue(judge(bypass(), modelService(), chat("我觉得差不多可以了")).judge(REQUEST).judgeFault(),
                "正文里没有 JSON 说明裁判没给出结论");
        assertTrue(judge(bypass(), modelService(), chat("{\"reason\":\"缺单测\"}")).judge(REQUEST).judgeFault(),
                "有 JSON 但缺 passed 字段同样没有结论");
    }

    @Test
    @DisplayName("裁判给出明确结论时不挂故障标记：不通过带原因，通过不带原因")
    void businessVerdictIsNotAFault() {
        ReviewVerdict failed = judge(bypass(), modelService(),
                chat("{\"passed\": false, \"reason\": \"新增测试未覆盖失败分支\"}")).judge(REQUEST);
        assertFalse(failed.judgeFault(), "有结论的不通过该走失败分支");
        assertFalse(failed.passed());
        assertEquals("新增测试未覆盖失败分支", failed.reason());

        ReviewVerdict passed = judge(bypass(), modelService(),
                chat("{\"passed\": true, \"reason\": \"测试全绿\"}")).judge(REQUEST);
        assertTrue(passed.passed());
        assertFalse(passed.judgeFault());
    }

    private static ReadOnlyReviewJudge judge(Optional<SettingsView> settings, ModelService modelService,
                                             SingleTurnChat chat) {
        SettingsProvider provider = mock(SettingsProvider.class);
        when(provider.current()).thenReturn(settings);
        return new ReadOnlyReviewJudge(provider, modelService, chat, new ObjectMapper());
    }

    /** 配了旁路模型（id=5）的设置：裁判优先用它。 */
    private static Optional<SettingsView> bypass() {
        return Optional.of(SettingsView.builder()
                .bypass(new BypassSettings(5L, false, false, false, false))
                .build());
    }

    private static ModelService modelService() {
        ModelService modelService = mock(ModelService.class);
        when(modelService.runtimeConfig(any(), any())).thenReturn(TextModelConfig.builder().build());
        return modelService;
    }

    private static ModelService throwingModelService() {
        ModelService modelService = mock(ModelService.class);
        when(modelService.runtimeConfig(any(), any())).thenThrow(new IllegalStateException("模型网关不可用"));
        return modelService;
    }

    private static SingleTurnChat chat(String reply) {
        SingleTurnChat chat = mock(SingleTurnChat.class);
        when(chat.call(any(), anyString(), anyString())).thenReturn(ChatResponseEntity.builder()
                .aiMessageEntity(AiMessageEntity.builder().text(reply).build())
                .build());
        return chat;
    }
}
