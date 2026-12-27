package com.summit.lx.workflow.api.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.anno.Tool;
import com.summit.core.anno.type.ToolProperty;
import com.summit.core.tool.AnnotationToolDefinitionFactory;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolExecutor;
import com.summit.core.tool.ToolRegistry;
import com.summit.lx.acp.application.port.AcpClient;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.mcp.infrastructure.server.McpHttpProtocolHandler;
import com.summit.lx.session.application.event.SessionsPurgedEvent;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.workflow.application.acp.ExternalTeamMcpRegistry;
import com.summit.lx.workflow.application.acp.ExternalTeamMcpRegistry.TeamMcpBinding;
import com.summit.lx.workflow.application.acp.ExternalTeamMcpService;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.CallSubAgentTool;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.PeekTeammateStateTool;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.SubAgentToolScope;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.TerminateSubAgentTool;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.communication.SendMailToAgentTool;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * 外部 ACP 团队回调 MCP 控制器与通用协议基座契约测试：
 * 锁死 ToolRegistry 单一真源 Schema、根执行属性不带 ROOT_SESSION_ID、回环与令牌撤销边界、
 * 2026-07-28 无状态协议、initialize 版本协商、参数契约拒绝越限入参及 GET/DELETE 显式 405。
 */
class ExternalTeamMcpControllerTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void toolsListSchemaMatchesToolAnnotationsExactly() throws Exception {
        ExternalTeamMcpRegistry registry = new ExternalTeamMcpRegistry();
        CallSubAgentTool callTool = mock(CallSubAgentTool.class);
        SendMailToAgentTool mailTool = mock(SendMailToAgentTool.class);
        PeekTeammateStateTool peekTool = mock(PeekTeammateStateTool.class);
        TerminateSubAgentTool termTool = mock(TerminateSubAgentTool.class);

        ExternalTeamMcpController controller = createController(registry, callTool, mailTool, peekTool, termTool);
        String token = registry.registerOrUpdate(new TeamMcpBinding(
                100L, 200L, 300L, "400", 500L, "/repo", AgentPermissionMode.DELEGATED_APPROVAL, 7L));

        ResponseEntity<String> resp = controller.handleJsonRpc(
                loopbackRequest(token),
                MAPPER.readTree("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}"));
        assertEquals(HttpStatus.OK, resp.getStatusCode());

        JsonNode root = MAPPER.readTree(resp.getBody());
        assertTrue(root.get("id").isIntegralNumber(), "数值型 JSON-RPC id 必须保持数字类型，禁止被序列化为字符串");
        JsonNode toolsNode = root.path("result").path("tools");
        assertEquals(4, toolsNode.size());

        Map<String, Class<?>> expectedClasses = Map.of(
                ToolCatalog.CALL_SUB_AGENT, CallSubAgentTool.class,
                ToolCatalog.SEND_MAIL_TO_AGENT, SendMailToAgentTool.class,
                ToolCatalog.PEEK_TEAMMATE_STATE, PeekTeammateStateTool.class,
                ToolCatalog.TERMINATE_SUB_AGENT, TerminateSubAgentTool.class
        );
        for (JsonNode descriptor : toolsNode) {
            String name = descriptor.path("name").asText();
            Class<?> toolClass = expectedClasses.get(name);
            assertNotNull(toolClass, "未预期的工具名: " + name);
            Tool anno = toolClass.getAnnotation(Tool.class);
            assertNotNull(anno);

            JsonNode propsNode = descriptor.path("inputSchema").path("properties");
            Set<String> expectedKeys = Arrays.stream(anno.parameters().properties())
                    .map(ToolProperty::key)
                    .collect(Collectors.toSet());
            Set<String> actualKeys = new java.util.HashSet<>();
            propsNode.fieldNames().forEachRemaining(actualKeys::add);
            assertEquals(expectedKeys, actualKeys, "工具 " + name + " 的参数字段必须与 @ToolProperty 完全一致");

            List<String> expectedRequired = List.of(anno.parameters().required());
            List<String> actualRequired = new java.util.ArrayList<>();
            descriptor.path("inputSchema").path("required").forEach(n -> actualRequired.add(n.asText()));
            assertEquals(expectedRequired, actualRequired, "工具 " + name + " 的必填项必须与 @ObjectValue.required 一致");

            // 19 位雪花 ID 超过 JS 安全整数上限，必须声明为 string 以避免外部 MCP 客户端精度丢失。
            if (propsNode.has("subSessionId")) {
                assertEquals("string", propsNode.path("subSessionId").path("type").asText(),
                        "工具 " + name + " 的 subSessionId 必须声明为 string");
            }
            if (propsNode.has("agentId")) {
                assertEquals("string", propsNode.path("agentId").path("type").asText(),
                        "工具 " + name + " 的 agentId 必须声明为 string");
            }
        }
    }

    @Test
    void toolsCallConstructsCommanderRootExecutionWithoutRootSessionId() throws Exception {
        ExternalTeamMcpRegistry registry = new ExternalTeamMcpRegistry();
        CallSubAgentTool callTool = mock(CallSubAgentTool.class);
        SendMailToAgentTool mailTool = mock(SendMailToAgentTool.class);
        PeekTeammateStateTool peekTool = mock(PeekTeammateStateTool.class);
        TerminateSubAgentTool termTool = mock(TerminateSubAgentTool.class);
        when(peekTool.execute(any())).thenReturn(ToolExecuteResult.success("{\"status\":\"RUNNING\"}"));
        when(termTool.execute(any())).thenReturn(ToolExecuteResult.success("terminated"));
        when(mailTool.execute(any())).thenReturn(ToolExecuteResult.success("sent"));

        ExternalTeamMcpController controller = createController(registry, callTool, mailTool, peekTool, termTool);
        String token = registry.registerOrUpdate(new TeamMcpBinding(
                100L, 200L, 300L, "400", 500L, "/repo", AgentPermissionMode.DELEGATED_APPROVAL, 9L));

        SubAgentToolScope realScope = new SubAgentToolScope(mock(SessionRepository.class));

        // 1) peek_teammate_state（使用 19 位雪花 ID 字符串，验证无损透传且不被 schema 拦截）
        controller.handleJsonRpc(loopbackRequest(token), MAPPER.readTree("""
                {"jsonrpc":"2.0","id":2,"method":"tools/call",
                 "params":{"name":"peek_teammate_state","arguments":{"subSessionId":"2136860204636303360"}}}
                """));
        ArgumentCaptor<ToolExecution> peekCaptor = ArgumentCaptor.forClass(ToolExecution.class);
        verify(peekTool).execute(peekCaptor.capture());
        ToolExecution peekExec = peekCaptor.getValue();
        assertFalse(realScope.isSubExecution(peekExec), "外部指挥者工具调用绝不能被判成子执行");
        assertNull(peekExec.getAttributes().get(ExecutionAttributes.ROOT_SESSION_ID));
        assertEquals("100", peekExec.getAttributes().get(ExecutionAttributes.SESSION_ID));
        assertEquals("200", peekExec.getAttributes().get(ExecutionAttributes.TEAM_ID));
        assertEquals("300", peekExec.getAttributes().get(ExecutionAttributes.AGENT_ID));
        assertNull(peekExec.getAttributes().get("workDir"), "不应写入无消费方的 workDir 属性");
        assertTrue(peekExec.getArgs().contains("\"subSessionId\":\"2136860204636303360\""),
                "19 位雪花 ID 必须无损透传到工具执行器");

        // 2) terminate_sub_agent
        controller.handleJsonRpc(loopbackRequest(token), MAPPER.readTree("""
                {"jsonrpc":"2.0","id":3,"method":"tools/call",
                 "params":{"name":"terminate_sub_agent","arguments":{"subSessionId":"2136860204636303360"}}}
                """));
        ArgumentCaptor<ToolExecution> termCaptor = ArgumentCaptor.forClass(ToolExecution.class);
        verify(termTool).execute(termCaptor.capture());
        assertFalse(realScope.isSubExecution(termCaptor.getValue()));
        assertTrue(termCaptor.getValue().getArgs().contains("\"subSessionId\":\"2136860204636303360\""));

        // 3) send_mail_to_agent 使用真实参数名 mailContent
        ResponseEntity<String> mailResp = controller.handleJsonRpc(loopbackRequest(token), MAPPER.readTree("""
                {"jsonrpc":"2.0","id":4,"method":"tools/call",
                 "params":{"name":"send_mail_to_agent","arguments":{"subSessionId":"2136860204636303360","mailContent":"请补充单测"}}}
                """));
        JsonNode mailBody = MAPPER.readTree(mailResp.getBody());
        assertFalse(mailBody.path("result").path("isError").asBoolean());
        ArgumentCaptor<ToolExecution> mailCaptor = ArgumentCaptor.forClass(ToolExecution.class);
        verify(mailTool).execute(mailCaptor.capture());
        assertTrue(mailCaptor.getValue().getArgs().contains("\"mailContent\":\"请补充单测\""));
    }

    @Test
    void rejectsNonLoopbackAndRevokesTokenOnSessionPurgeAndTeamSwitchChangesSignature() throws Exception {
        ExternalTeamMcpRegistry registry = new ExternalTeamMcpRegistry();
        ExternalTeamMcpController controller = createController(
                registry, mock(CallSubAgentTool.class), mock(SendMailToAgentTool.class),
                mock(PeekTeammateStateTool.class), mock(TerminateSubAgentTool.class));

        String tokenTeamA = registry.registerOrUpdate(new TeamMcpBinding(
                100L, 200L, 300L, "400", 500L, "/repo", AgentPermissionMode.DELEGATED_APPROVAL, 1L));
        String sigA = new AcpClient.SessionBootstrap(
                List.of(new AcpClient.McpServerSpec("lingxi-collab", "http://127.0.0.1:8088/internal/acp-collab-mcp",
                        Map.of("Authorization", "Bearer " + tokenTeamA))),
                "roster A").mcpSignature();

        // 非回环拒绝 403
        MockHttpServletRequest remoteReq = new MockHttpServletRequest();
        remoteReq.setRemoteAddr("192.168.1.50");
        remoteReq.addHeader("Authorization", "Bearer " + tokenTeamA);
        ResponseEntity<String> forbidden = controller.handleJsonRpc(
                remoteReq, MAPPER.readTree("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}"));
        assertEquals(HttpStatus.FORBIDDEN, forbidden.getStatusCode());

        // 切换团队后轮换新令牌，旧令牌立即 401，且 mcpSignature 必然变化（驱动远端 ACP 重建会话）
        String tokenTeamB = registry.registerOrUpdate(new TeamMcpBinding(
                100L, 201L, 300L, "401", 501L, "/repo", AgentPermissionMode.DELEGATED_APPROVAL, 2L));
        assertNotEquals(tokenTeamA, tokenTeamB);
        String sigB = new AcpClient.SessionBootstrap(
                List.of(new AcpClient.McpServerSpec("lingxi-collab", "http://127.0.0.1:8088/internal/acp-collab-mcp",
                        Map.of("Authorization", "Bearer " + tokenTeamB))),
                "roster B").mcpSignature();
        assertNotEquals(sigA, sigB, "更换团队导致令牌轮换时 mcpSignature 必须变化");
        assertEquals(HttpStatus.UNAUTHORIZED, controller.handleJsonRpc(
                loopbackRequest(tokenTeamA), MAPPER.readTree("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"ping\"}")).getStatusCode());

        // 会话清理事件撤销剩余令牌
        registry.onSessionsPurged(new SessionsPurgedEvent(List.of(100L)));
        assertEquals(HttpStatus.UNAUTHORIZED, controller.handleJsonRpc(
                loopbackRequest(tokenTeamB), MAPPER.readTree("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"ping\"}")).getStatusCode());
    }

    @Test
    void supportsStatelessMcp2026DiscoverAndToolCalls() throws Exception {
        ExternalTeamMcpRegistry registry = new ExternalTeamMcpRegistry();
        PeekTeammateStateTool peekTool = mock(PeekTeammateStateTool.class);
        when(peekTool.execute(any())).thenReturn(ToolExecuteResult.success("{\"status\":\"IDLE\"}"));
        ExternalTeamMcpController controller = createController(
                registry, mock(CallSubAgentTool.class), mock(SendMailToAgentTool.class),
                peekTool, mock(TerminateSubAgentTool.class));
        String token = registry.registerOrUpdate(new TeamMcpBinding(
                100L, 200L, 300L, "400", 500L, "/repo", AgentPermissionMode.DELEGATED_APPROVAL, 1L));

        MockHttpServletRequest discoverReq = loopbackRequest(token);
        discoverReq.addHeader("MCP-Protocol-Version", "2026-07-28");
        ResponseEntity<String> discoverResp = controller.handleJsonRpc(
                discoverReq, MAPPER.readTree("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"server/discover\"}"));
        assertEquals(HttpStatus.OK, discoverResp.getStatusCode());
        assertEquals("2026-07-28", discoverResp.getHeaders().getFirst("MCP-Protocol-Version"));
        JsonNode discoverBody = MAPPER.readTree(discoverResp.getBody());
        assertTrue(discoverBody.get("id").isIntegralNumber(), "数值 id 必须原样回传为 JSON 数字");
        assertEquals(1, discoverBody.get("id").intValue());
        JsonNode discoverResult = discoverBody.path("result");
        assertEquals("complete", discoverResult.path("resultType").asText());
        assertTrue(discoverResult.get("ttlMs").isIntegralNumber(), "ttlMs 必须为 JSON 数字");
        assertEquals("lingxi-collab-mcp",
                discoverResult.path("_meta").path("io.modelcontextprotocol/serverInfo").path("name").asText());
        assertTrue(discoverResult.path("capabilities").has("tools"));

        MockHttpServletRequest listReq = loopbackRequest(token);
        listReq.addHeader("MCP-Protocol-Version", "2026-07-28");
        ResponseEntity<String> listResp = controller.handleJsonRpc(
                listReq, MAPPER.readTree("{\"jsonrpc\":\"2.0\",\"id\":\"2\",\"method\":\"tools/list\"}"));
        JsonNode listBody = MAPPER.readTree(listResp.getBody());
        assertTrue(listBody.get("id").isTextual(), "字符串 id 必须原样回传为 JSON 字符串");
        JsonNode listResult = listBody.path("result");
        assertEquals("complete", listResult.path("resultType").asText());
        assertEquals(4, listResult.path("tools").size());

        MockHttpServletRequest callReq = loopbackRequest(token);
        callReq.addHeader("MCP-Protocol-Version", "2026-07-28");
        ResponseEntity<String> callResp = controller.handleJsonRpc(callReq, MAPPER.readTree("""
                {"jsonrpc":"2.0","id":3,"method":"tools/call",
                 "params":{"name":"peek_teammate_state","arguments":{"subSessionId":"901"}}}
                """));
        JsonNode callResult = MAPPER.readTree(callResp.getBody()).path("result");
        assertEquals("complete", callResult.path("resultType").asText());
        assertFalse(callResult.path("isError").asBoolean());

        // 参数契约与模型链路同口径：未声明字段按 -32602 拒绝，不委托执行
        MockHttpServletRequest invalidReq = loopbackRequest(token);
        invalidReq.addHeader("MCP-Protocol-Version", "2026-07-28");
        ResponseEntity<String> invalidResp = controller.handleJsonRpc(invalidReq, MAPPER.readTree("""
                {"jsonrpc":"2.0","id":4,"method":"tools/call",
                 "params":{"name":"peek_teammate_state","arguments":{"subSessionId":"901","undeclared":1}}}
                """));
        JsonNode invalidBody = MAPPER.readTree(invalidResp.getBody());
        assertEquals(-32602, invalidBody.path("error").path("code").asInt());
        verify(peekTool, times(1)).execute(any());
    }

    @Test
    void negotiatesInitializeVersionAndReturns405WithAllowHeaderOnGetAndDelete() throws Exception {
        ExternalTeamMcpRegistry registry = new ExternalTeamMcpRegistry();
        ExternalTeamMcpController controller = createController(
                registry, mock(CallSubAgentTool.class), mock(SendMailToAgentTool.class),
                mock(PeekTeammateStateTool.class), mock(TerminateSubAgentTool.class));
        String token = registry.registerOrUpdate(new TeamMcpBinding(
                100L, 200L, 300L, "400", 500L, "/repo", AgentPermissionMode.DELEGATED_APPROVAL, 1L));

        // 1) initialize 支持的版本原样协商，不支持的版本回落服务端受支持版本
        ResponseEntity<String> supportedResp = controller.handleJsonRpc(
                loopbackRequest(token),
                MAPPER.readTree("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-11-25\"}}"));
        assertEquals("2025-11-25",
                MAPPER.readTree(supportedResp.getBody()).path("result").path("protocolVersion").asText());

        ResponseEntity<String> unsupportedResp = controller.handleJsonRpc(
                loopbackRequest(token),
                MAPPER.readTree("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2099-01-01\"}}"));
        assertEquals("2025-03-26",
                MAPPER.readTree(unsupportedResp.getBody()).path("result").path("protocolVersion").asText());

        // 声明 2026-07-28 的无状态请求误调 initialize：按有状态协商，响应不得回写无状态协议头
        MockHttpServletRequest statelessInitReq = loopbackRequest(token);
        statelessInitReq.addHeader("MCP-Protocol-Version", "2026-07-28");
        ResponseEntity<String> statelessInitResp = controller.handleJsonRpc(statelessInitReq,
                MAPPER.readTree("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2026-07-28\"}}"));
        assertEquals("2025-03-26",
                MAPPER.readTree(statelessInitResp.getBody()).path("result").path("protocolVersion").asText());
        assertNull(statelessInitResp.getHeaders().getFirst("MCP-Protocol-Version"), "initialize 响应不得携带无状态协议头");

        // 2) GET / DELETE 返回 405 且带 Allow: POST
        MockHttpServletRequest getReq = loopbackRequest(token);
        getReq.setMethod("GET");
        ResponseEntity<String> getResp = controller.handleGet(getReq);
        assertEquals(HttpStatus.METHOD_NOT_ALLOWED, getResp.getStatusCode());
        assertEquals("POST", getResp.getHeaders().getFirst(HttpHeaders.ALLOW));

        MockHttpServletRequest deleteReq = loopbackRequest(token);
        deleteReq.setMethod("DELETE");
        ResponseEntity<String> deleteResp = controller.handleDelete(deleteReq);
        assertEquals(HttpStatus.METHOD_NOT_ALLOWED, deleteResp.getStatusCode());
        assertEquals("POST", deleteResp.getHeaders().getFirst(HttpHeaders.ALLOW));
    }

    @Test
    void generalDelegationScopeExposesAllFourCollaborationToolsAndOmitsTeamId() throws Exception {
        ExternalTeamMcpRegistry registry = new ExternalTeamMcpRegistry();
        CallSubAgentTool callTool = mock(CallSubAgentTool.class);
        SendMailToAgentTool mailTool = mock(SendMailToAgentTool.class);
        PeekTeammateStateTool peekTool = mock(PeekTeammateStateTool.class);
        TerminateSubAgentTool termTool = mock(TerminateSubAgentTool.class);
        when(peekTool.execute(any())).thenReturn(ToolExecuteResult.success("{\"status\":\"RUNNING\"}"));
        when(mailTool.execute(any())).thenReturn(ToolExecuteResult.success("sent"));
        when(termTool.execute(any())).thenReturn(ToolExecuteResult.success("terminated"));

        ExternalTeamMcpController controller = createController(registry, callTool, mailTool, peekTool, termTool);
        String soloToken = registry.registerOrUpdate(new TeamMcpBinding(
                100L, null, 300L, "400", 500L, "/repo", AgentPermissionMode.DELEGATED_APPROVAL, 1L));

        // 1) 通用委派档位暴露全部 4 个协作工具（委派、邮件、窥探、终止）
        ResponseEntity<String> listResp = controller.handleJsonRpc(
                loopbackRequest(soloToken),
                MAPPER.readTree("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}"));
        JsonNode toolsNode = MAPPER.readTree(listResp.getBody()).path("result").path("tools");
        assertEquals(4, toolsNode.size());
        Set<String> toolNames = new java.util.HashSet<>();
        toolsNode.forEach(n -> toolNames.add(n.path("name").asText()));
        assertEquals(Set.of(ToolCatalog.CALL_SUB_AGENT, ToolCatalog.SEND_MAIL_TO_AGENT,
                ToolCatalog.PEEK_TEAMMATE_STATE, ToolCatalog.TERMINATE_SUB_AGENT), toolNames);

        // 2) 通用委派档位可正常调用 peek_teammate_state 与 send_mail_to_agent，且不写入 TEAM_ID / ROOT_SESSION_ID
        ResponseEntity<String> peekResp = controller.handleJsonRpc(loopbackRequest(soloToken), MAPPER.readTree("""
                {"jsonrpc":"2.0","id":2,"method":"tools/call",
                 "params":{"name":"peek_teammate_state","arguments":{"subSessionId":"901"}}}
                """));
        assertFalse(MAPPER.readTree(peekResp.getBody()).path("result").path("isError").asBoolean());
        ArgumentCaptor<ToolExecution> peekCaptor = ArgumentCaptor.forClass(ToolExecution.class);
        verify(peekTool).execute(peekCaptor.capture());
        assertNull(peekCaptor.getValue().getAttributes().get(ExecutionAttributes.TEAM_ID));
        assertNull(peekCaptor.getValue().getAttributes().get(ExecutionAttributes.ROOT_SESSION_ID));

        ResponseEntity<String> mailResp = controller.handleJsonRpc(loopbackRequest(soloToken), MAPPER.readTree("""
                {"jsonrpc":"2.0","id":22,"method":"tools/call",
                 "params":{"name":"send_mail_to_agent","arguments":{"subSessionId":"901","mailContent":"补充说明"}}}
                """));
        assertFalse(MAPPER.readTree(mailResp.getBody()).path("result").path("isError").asBoolean());
        ArgumentCaptor<ToolExecution> mailCaptor = ArgumentCaptor.forClass(ToolExecution.class);
        verify(mailTool).execute(mailCaptor.capture());
        assertNull(mailCaptor.getValue().getAttributes().get(ExecutionAttributes.TEAM_ID));
        assertNull(mailCaptor.getValue().getAttributes().get(ExecutionAttributes.ROOT_SESSION_ID));

        // 3) 调用 terminate_sub_agent 时不能写入 TEAM_ID 或 ROOT_SESSION_ID
        controller.handleJsonRpc(loopbackRequest(soloToken), MAPPER.readTree("""
                {"jsonrpc":"2.0","id":3,"method":"tools/call",
                 "params":{"name":"terminate_sub_agent","arguments":{"subSessionId":"901"}}}
                """));
        ArgumentCaptor<ToolExecution> captor = ArgumentCaptor.forClass(ToolExecution.class);
        verify(termTool).execute(captor.capture());
        assertNull(captor.getValue().getAttributes().get(ExecutionAttributes.TEAM_ID));
        assertNull(captor.getValue().getAttributes().get(ExecutionAttributes.ROOT_SESSION_ID));
        assertEquals("100", captor.getValue().getAttributes().get(ExecutionAttributes.SESSION_ID));
        assertEquals("300", captor.getValue().getAttributes().get(ExecutionAttributes.AGENT_ID));

        // 4) 同会话 通用委派 ↔ 团队指挥者 双向切换均必须轮换令牌，旧令牌立即 401
        String teamToken = registry.registerOrUpdate(new TeamMcpBinding(
                100L, 200L, 300L, "401", 501L, "/repo", AgentPermissionMode.DELEGATED_APPROVAL, 2L));
        assertNotEquals(soloToken, teamToken);
        assertEquals(HttpStatus.UNAUTHORIZED, controller.handleJsonRpc(
                loopbackRequest(soloToken), MAPPER.readTree("{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"ping\"}")).getStatusCode());

        String soloTokenAgain = registry.registerOrUpdate(new TeamMcpBinding(
                100L, null, 300L, "402", 502L, "/repo", AgentPermissionMode.DELEGATED_APPROVAL, 3L));
        assertNotEquals(teamToken, soloTokenAgain);
        assertEquals(HttpStatus.UNAUTHORIZED, controller.handleJsonRpc(
                loopbackRequest(teamToken), MAPPER.readTree("{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"ping\"}")).getStatusCode());
    }

    private static ExternalTeamMcpController createController(ExternalTeamMcpRegistry registry,
                                                              CallSubAgentTool callTool,
                                                              SendMailToAgentTool mailTool,
                                                              PeekTeammateStateTool peekTool,
                                                              TerminateSubAgentTool termTool) {
        ToolRegistry toolRegistry = new ToolRegistry(List.of());
        AnnotationToolDefinitionFactory factory = new AnnotationToolDefinitionFactory(MAPPER);
        registerAnnotatedTool(toolRegistry, factory, CallSubAgentTool.class, callTool);
        registerAnnotatedTool(toolRegistry, factory, SendMailToAgentTool.class, mailTool);
        registerAnnotatedTool(toolRegistry, factory, PeekTeammateStateTool.class, peekTool);
        registerAnnotatedTool(toolRegistry, factory, TerminateSubAgentTool.class, termTool);
        ExternalTeamMcpService service = new ExternalTeamMcpService(registry, toolRegistry, MAPPER);
        return new ExternalTeamMcpController(new McpHttpProtocolHandler(), service);
    }

    private static <T extends ToolExecutor> void registerAnnotatedTool(ToolRegistry toolRegistry,
                                                                       AnnotationToolDefinitionFactory factory,
                                                                       Class<T> toolClass,
                                                                       T executor) {
        Tool annotation = toolClass.getAnnotation(Tool.class);
        assertNotNull(annotation, "测试工具缺少 @Tool 注解: " + toolClass.getName());
        toolRegistry.register(factory.create(annotation, executor));
    }

    private static MockHttpServletRequest loopbackRequest(String token) {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("127.0.0.1");
        req.addHeader("Authorization", "Bearer " + token);
        return req;
    }
}
