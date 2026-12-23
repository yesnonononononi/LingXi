package com.summit.lx.agent.api.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.ddd.application.vo.Result;
import com.summit.lx.agent.application.command.AgentCommand;
import com.summit.lx.agent.application.service.AgentService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Agent 保存接口的线上载荷契约。
 *
 * <p>保存请求体是前端按 {@code AgentVO} 整表回填的，接口层只要有一个前端会发的字段
 * 认不出来，Jackson 就在反序列化阶段拒掉整个请求（{@code Unrecognized field}），
 * 表现为「只想改一个开关，结果所有字段都存不进去」。所以这里用前端真实发送的键集
 * 直接反序列化，缺一个就红。</p>
 */
class AgentSavePayloadTest {

    /** 与前端 {@code useAgentsTab.ts} 的 update/add 请求体保持一致。 */
    private static final String FRONTEND_PAYLOAD = """
            {"id":7,"name":"审稿人","modelId":3,"followDefaultModel":false,"description":"挑错别字",
             "avatar":"🦀","prompt":"你是一名审稿人","toolList":["read_file"],
             "delegatable":true}
            """;

    @Test
    @DisplayName("前端保存载荷能被接口层完整接收，并原样交给应用层")
    void frontendPayloadIsFullyAccepted() throws Exception {
        AgentService service = mock(AgentService.class);
        when(service.update(any())).thenReturn(Result.success(null));
        AgentController controller = new AgentController(service);

        controller.update(new ObjectMapper().readValue(FRONTEND_PAYLOAD, AgentCommand.class));

        ArgumentCaptor<AgentCommand> captor = ArgumentCaptor.forClass(AgentCommand.class);
        verify(service).update(captor.capture());
        AgentCommand command = captor.getValue();
        assertEquals(7L, command.getId());
        assertEquals("审稿人", command.getName());
        assertEquals(3L, command.getModelId());
        assertEquals(Boolean.FALSE, command.getFollowDefaultModel(), "followDefaultModel 应随载荷落到命令上");
        assertEquals("🦀", command.getAvatar());
        assertTrue(command.getDelegatable(), "delegatable 应随载荷落到命令上");
    }
}
