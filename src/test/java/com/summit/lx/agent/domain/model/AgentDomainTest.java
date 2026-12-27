package com.summit.lx.agent.domain.model;

import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.model.AgentPermissionMode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@code Agent} 领域不变量：变更方法必须「要么改，要么抛」，不得静默丢弃非法输入。
 *
 * <p>静默忽略会让前端以为改成功了、后端却返回成功却没改——所以统一 fail-loud，
 * 抛 {@link ClientException}（全局异常处理器认它，不会退化成 HTTP 500）。</p>
 */
class AgentDomainTest {

    private Agent agent() {
        return Agent.builder().id(1L).build();
    }

    @Test
    @DisplayName("名称空白或超长：抛业务异常，不得静默忽略")
    void rejectsBlankAndOverlongName() {
        assertThrows(ClientException.class, () -> agent().changeName(null));
        assertThrows(ClientException.class, () -> agent().changeName("   "));

        ClientException tooLong = assertThrows(ClientException.class,
                () -> agent().changeName("x".repeat(Agent.NAME_MAX_LENGTH + 1)));
        assertTrue(tooLong.getMessage().contains(String.valueOf(Agent.NAME_MAX_LENGTH)),
                "提示必须带上长度上限，便于定位：" + tooLong.getMessage());
    }

    @Test
    @DisplayName("名称合法：写入并刷新更新时间")
    void acceptsValidName() {
        Agent agent = agent();
        agent.changeName("客服助手");
        assertEquals("客服助手", agent.getName());
        assertNotNull(agent.getUpdateAt());
    }

    @Test
    @DisplayName("模型绑定三态：跟随默认清掉已绑定模型，取消跟随必须有具体模型")
    void changesModelBinding() {
        Agent agent = agent();
        agent.changeModelBinding(9L, false);
        assertEquals(9L, agent.getModelId());
        assertFalse(agent.isFollowDefaultModel(), "绑定具体模型即取消跟随位");

        agent.changeModelBinding(null, true);
        assertNull(agent.getModelId(), "跟随默认模型与绑定具体模型互斥");
        assertTrue(agent.isFollowDefaultModel());

        ClientException error = assertThrows(ClientException.class, () -> agent.changeModelBinding(null, false));
        assertEquals(Agent.MODEL_REQUIRED_MESSAGE, error.getMessage());
        assertTrue(agent.isFollowDefaultModel(), "被拒的写入不得改动已存值");
    }

    @Test
    @DisplayName("思考强度可声明可清除：预设与自定义强度都收，形态不合法当场拒")
    void declaresAndClearsReasoningEffort() {
        Agent agent = agent();
        agent.changeReasoningEffort("low");
        assertEquals("low", agent.getReasoningEffort());

        agent.changeReasoningEffort("ultra");
        assertEquals("ultra", agent.getReasoningEffort(), "命中不了预设的值是自定义强度");

        ClientException error = assertThrows(ClientException.class, () -> agent.changeReasoningEffort("two words"));
        assertTrue(error.getMessage().contains("two words"));
        assertEquals("ultra", agent.getReasoningEffort(), "被拒的写入不得改动已存值");

        agent.changeReasoningEffort(null);
        assertNull(agent.getReasoningEffort());
    }

    @Test
    @DisplayName("提示词空或超长：拒绝；合法则写入")
    void validatesPrompt() {
        assertThrows(ClientException.class, () -> agent().changePrompt(null));
        assertThrows(ClientException.class, () -> agent().changePrompt("  "));
        assertThrows(ClientException.class, () -> agent().changePrompt("p".repeat(Agent.PROMPT_MAX_LENGTH + 1)));

        Agent agent = agent();
        agent.changePrompt("你是助手");
        assertEquals("你是助手", agent.getPrompt());
    }

    @Test
    @DisplayName("描述超长：拒绝；空串可清空")
    void validatesDescription() {
        assertThrows(ClientException.class,
                () -> agent().changeDescription("d".repeat(Agent.DESCRIPTION_MAX_LENGTH + 1)));

        Agent agent = agent();
        agent.changeDescription("描述");
        assertEquals("描述", agent.getDescription());
        agent.changeDescription("");
        assertEquals("", agent.getDescription());
    }

    @Test
    @DisplayName("头像超长：拒绝；空串清空为 null")
    void validatesAvatar() {
        assertThrows(ClientException.class,
                () -> agent().changeAvatar("a".repeat(Agent.AVATAR_MAX_LENGTH + 1)));

        Agent agent = agent();
        agent.changeAvatar("🙂");
        assertEquals("🙂", agent.getAvatar());
        agent.changeAvatar("");
        assertNull(agent.getAvatar());
    }

    @Test
    @DisplayName("工具清单为空引用：拒绝；超量：拒绝；含空白项：拒绝")
    void rejectsInvalidToolList() {
        assertThrows(ClientException.class, () -> agent().changeTools(null));
        assertThrows(ClientException.class, () -> agent().changeTools(overSizedTools()));
        assertThrows(ClientException.class, () -> agent().changeTools(List.of("read_file", " ")));
    }

    @Test
    @DisplayName("工具清单合法：整体替换，空清单是合法结果")
    void acceptsValidToolList() {
        Agent agent = agent();
        agent.changeTools(List.of("read_file", "edit_file"));
        assertEquals(List.of("read_file", "edit_file"), agent.getToolList());

        agent.changeTools(List.of());
        assertEquals(List.of(), agent.getToolList());
    }

    @Test
    @DisplayName("状态变更：写入数值")
    void changesStatus() {
        Agent agent = agent();
        agent.changeStatus(Agent.STATUS_ENABLED);
        assertEquals(Agent.STATUS_ENABLED, agent.getStatus());
    }

    @Test
    @DisplayName("权限来源：两个方向互斥，空档位拒绍写入，默认智能体不可跟随")
    void changesPermissionBinding() {
        Agent agent = agent();
        assertNull(agent.getPermissionMode(), "未配置即没有具体档位");
        assertFalse(agent.isFollowDefaultPermission(), "未配置不自动等于跟随");

        assertThrows(ClientException.class, () -> agent.changePermissionBinding(null, false));
        agent.changePermissionBinding(AgentPermissionMode.READ_ONLY_REVIEW, false);
        assertEquals(AgentPermissionMode.READ_ONLY_REVIEW, agent.getPermissionMode(), "只读访问也是可选档位");

        agent.changePermissionBinding(null, true);
        assertTrue(agent.isFollowDefaultPermission());
        assertNull(agent.getPermissionMode(), "跟随默认档位时清掉已绑定档位");

        agent.changePermissionBinding(AgentPermissionMode.FULL_ACCESS, false);
        assertEquals(AgentPermissionMode.FULL_ACCESS, agent.getPermissionMode());
        assertFalse(agent.isFollowDefaultPermission());
        assertNotNull(agent.getUpdateAt());

        Agent defaultAgent = Agent.builder().id(1L).kind(AgentKind.SYSTEM).builtinKey(Agent.BUILTIN_KEY_DEFAULT).build();
        assertThrows(ClientException.class, () -> defaultAgent.changePermissionBinding(null, true),
                "默认智能体的档位就是全局档位，跟随等于自指");
    }

    @Test
    @DisplayName("默认智能体：不可禁用、不可设为通用子代理；其它内置与普通 Agent 不受限")
    void defaultAgentCannotBeDisabledOrDelegatable() {
        Agent defaultAgent = Agent.builder().id(1L).kind(AgentKind.SYSTEM).builtinKey(Agent.BUILTIN_KEY_DEFAULT).build();
        assertThrows(ClientException.class, () -> defaultAgent.changeStatus(0));
        assertThrows(ClientException.class, () -> defaultAgent.changeDelegatable(true));
        defaultAgent.changeStatus(Agent.STATUS_ENABLED);
        assertFalse(defaultAgent.isDelegatable(), "被拒的写入不得改动已存值");

        Agent browser = Agent.builder().id(2L).kind(AgentKind.SYSTEM).builtinKey(Agent.BUILTIN_KEY_BROWSER_CONTROL).build();
        browser.changeStatus(0);
        browser.changeDelegatable(true);
        assertTrue(browser.isDelegatable());
    }

    @Test
    @DisplayName("分类与结构主键一致性：kind 与 builtinKey / externalPeerKey 矛盾时立即失败")
    void enforcesKindAndIdentityKeyConsistency() {
        Agent system = Agent.builder().id(1L).kind(AgentKind.SYSTEM).builtinKey(Agent.BUILTIN_KEY_DEFAULT).build();
        assertEquals(AgentKind.SYSTEM, system.getKind());
        assertTrue(system.isBuiltinDefault());

        Agent external = Agent.builder().id(2L).kind(AgentKind.EXTERNAL).externalPeerKey("antigravity").build();
        assertEquals(AgentKind.EXTERNAL, external.getKind());
        assertTrue(external.isExternal());

        Agent custom = Agent.builder().id(3L).build();
        assertEquals(AgentKind.CUSTOM, custom.getKind());

        // CUSTOM 或缺省 kind 携带 builtinKey / externalPeerKey 一律拒绝
        assertThrows(IllegalStateException.class,
                () -> Agent.builder().id(4L).kind(AgentKind.CUSTOM).builtinKey(Agent.BUILTIN_KEY_DEFAULT).build());
        assertThrows(IllegalStateException.class,
                () -> Agent.builder().id(5L).builtinKey(Agent.BUILTIN_KEY_DEFAULT).build());
        assertThrows(IllegalStateException.class,
                () -> Agent.builder().id(6L).kind(AgentKind.CUSTOM).externalPeerKey("antigravity").build());
        assertThrows(IllegalStateException.class,
                () -> Agent.builder().id(7L).externalPeerKey("antigravity").build());
        // SYSTEM / EXTERNAL 缺少对应主键或混带另一侧主键一律拒绝
        assertThrows(IllegalStateException.class,
                () -> Agent.builder().id(8L).kind(AgentKind.SYSTEM).build());
        assertThrows(IllegalStateException.class,
                () -> Agent.builder().id(9L).kind(AgentKind.EXTERNAL).build());
        assertThrows(IllegalStateException.class,
                () -> Agent.builder().id(10L).kind(AgentKind.SYSTEM)
                        .builtinKey(Agent.BUILTIN_KEY_DEFAULT).externalPeerKey("antigravity").build());
    }

    private static List<String> overSizedTools() {
        List<String> tools = new ArrayList<>();
        for (int i = 0; i <= Agent.TOOL_MAX_SIZE; i++) {
            tools.add("tool_" + i);
        }
        return tools;
    }
}
