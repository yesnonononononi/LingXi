package com.summit.lx.agent.infrastructure.seed;

import com.summit.lx.agent.domain.model.Agent;
import com.summit.lx.agent.domain.model.AgentKind;
import com.summit.lx.agent.domain.repository.AgentRepository;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.tools.application.port.ToolCatalog;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * 启动期播种只补不覆盖：内置记录缺失时按出厂定义建一条，已存在时一个字段都不动。
 */
class BuiltinAgentSeederTest {

    private final AgentRepository repository = mock(AgentRepository.class);

    @Test
    @DisplayName("缺则种：出厂定义各播一条，默认智能体带着基础工具集且不可委派")
    void seedsMissingBuiltinAgents() {
        when(repository.findByBuiltinKey(anyString())).thenReturn(Optional.empty());

        new BuiltinAgentSeeder(repository).run(null);

        ArgumentCaptor<Agent> saved = ArgumentCaptor.forClass(Agent.class);
        verify(repository, times(2)).save(saved.capture());

        Agent browser = seeded(saved, Agent.BUILTIN_KEY_BROWSER_CONTROL);
        assertEquals(AgentKind.SYSTEM, browser.getKind());
        assertEquals("low", browser.getReasoningEffort(), "浏览器操控出厂档位就是预设 low");
        assertEquals(java.util.List.of(Agent.BUILTIN_KEY_BROWSER_CONTROL), browser.getRequireSkills(),
                "浏览器操控出厂预置 browser-control 技能，避免弱模型漏读");
        assertNull(browser.getModelId(), "出厂不绑定模型：跟随用户当前选中的默认模型");
        assertTrue(browser.isDelegatable(), "通用子代理必须进可委派目录");
        assertTrue(browser.enabled());
        assertNull(browser.getAvatar(), "出厂不带 Emoji 头像：无头像时前端按名字生成首字符头像");

        Agent defaultAgent = seeded(saved, Agent.BUILTIN_KEY_DEFAULT);
        assertEquals(AgentKind.SYSTEM, defaultAgent.getKind());
        assertTrue(defaultAgent.isBuiltinDefault());
        assertEquals(ToolCatalog.DEFAULT_AGENT_TOOLS, defaultAgent.getToolList(),
                "默认智能体的工具清单就是基础工具集，工具授权真源从此只有 Agent 记录");
        assertTrue(defaultAgent.getRequireSkills().isEmpty(), "默认智能体不预置任何专用技能");
        assertFalse(defaultAgent.isDelegatable(), "默认智能体就是会话自己，不进可委派目录");
        assertTrue(defaultAgent.isFollowDefaultModel(), "出厂即跟随默认模型");
        assertNull(defaultAgent.getReasoningEffort(), "思考强度沿用全局设置");
        assertEquals(AgentPermissionMode.APPROVAL_REQUIRED, defaultAgent.getPermissionMode(),
                "出厂显式落档位：默认智能体的档位就是全局权限，不能靠空值缺省");
        assertFalse(defaultAgent.isFollowDefaultPermission(), "默认智能体不允许跟随默认档位");
        assertTrue(defaultAgent.enabled());
        assertNull(defaultAgent.getAvatar(), "出厂不带 Emoji 头像：无头像时前端按名字生成首字符头像");
    }

    private static Agent seeded(ArgumentCaptor<Agent> saved, String builtinKey) {
        return saved.getAllValues().stream()
                .filter(agent -> builtinKey.equals(agent.getBuiltinKey()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("缺少内置定义: " + builtinKey));
    }

    @Test
    @DisplayName("已有同键记录时原样保留：用户改过的档位与名字不被出厂值覆盖")
    void existingBuiltinAgentIsLeftUntouched() {
        Agent existing = Agent.builder().id(1L).kind(AgentKind.SYSTEM).builtinKey(Agent.BUILTIN_KEY_BROWSER_CONTROL)
                .name("我的浏览器助手").prompt("我改过的提示词").reasoningEffort("high").build();
        Agent existingDefault = Agent.builder().id(2L).kind(AgentKind.SYSTEM).builtinKey(Agent.BUILTIN_KEY_DEFAULT)
                .name("我的默认智能体").prompt("我改过的提示词").build();
        when(repository.findByBuiltinKey(Agent.BUILTIN_KEY_BROWSER_CONTROL)).thenReturn(Optional.of(existing));
        when(repository.findByBuiltinKey(Agent.BUILTIN_KEY_DEFAULT)).thenReturn(Optional.of(existingDefault));

        new BuiltinAgentSeeder(repository).run(null);

        verify(repository, never()).save(any());
        verify(repository, never()).updateById(any());
    }
}
