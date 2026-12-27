package com.summit.lx.agent.infrastructure.seed;

import com.summit.lx.agent.domain.model.Agent;
import com.summit.lx.agent.domain.model.AgentKind;
import com.summit.lx.agent.domain.repository.AgentRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * 出厂 Emoji 头像下线后的存量清理：只认旧版出厂值，用户自设的头像不动，重复启动不再写。
 */
class BuiltinAgentAvatarCleanupTest {

    private final AgentRepository repository = mock(AgentRepository.class);

    @Test
    @DisplayName("库存头像等于旧出厂 Emoji：清空并落盘一次，再跑一遍不再写")
    void clearsRetiredEmojiAvatar() {
        Agent defaultAgent = Agent.builder().id(1L).kind(AgentKind.SYSTEM)
                .builtinKey(Agent.BUILTIN_KEY_DEFAULT).avatar("🤖").build();
        when(repository.findByBuiltinKey(anyString())).thenReturn(Optional.empty());
        when(repository.findByBuiltinKey(Agent.BUILTIN_KEY_DEFAULT)).thenReturn(Optional.of(defaultAgent));

        new BuiltinAgentAvatarCleanup(repository).run(null);

        ArgumentCaptor<Agent> updated = ArgumentCaptor.forClass(Agent.class);
        verify(repository, times(1)).updateById(updated.capture());
        assertNull(updated.getValue().getAvatar(), "旧版出厂 Emoji 头像必须清空");

        new BuiltinAgentAvatarCleanup(repository).run(null);
        verify(repository, times(1)).updateById(any());
    }

    @Test
    @DisplayName("用户自设的头像原样保留：只有旧版出厂 Emoji 才清")
    void keepsUserChosenAvatar() {
        Agent browser = Agent.builder().id(2L).kind(AgentKind.SYSTEM)
                .builtinKey(Agent.BUILTIN_KEY_BROWSER_CONTROL).avatar("🎨").build();
        Agent defaultAgent = Agent.builder().id(3L).kind(AgentKind.SYSTEM)
                .builtinKey(Agent.BUILTIN_KEY_DEFAULT)
                .avatar("https://example.com/a.png").build();
        when(repository.findByBuiltinKey(Agent.BUILTIN_KEY_BROWSER_CONTROL)).thenReturn(Optional.of(browser));
        when(repository.findByBuiltinKey(Agent.BUILTIN_KEY_DEFAULT)).thenReturn(Optional.of(defaultAgent));

        new BuiltinAgentAvatarCleanup(repository).run(null);

        verify(repository, never()).updateById(any());
        assertEquals("🎨", browser.getAvatar(), "用户自设的 Emoji 头像不该被动");
        assertEquals("https://example.com/a.png", defaultAgent.getAvatar(), "用户自设的图片头像不该被动");
    }
}
