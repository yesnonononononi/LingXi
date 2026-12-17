package com.summit.dp.agent.infrastructure.seed;

import com.summit.dp.agent.domain.model.Agent;
import com.summit.dp.agent.domain.repository.AgentRepository;
import com.summit.dp.shared.model.ReasoningEffort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 启动期播种只补不覆盖：内置记录缺失时按出厂定义建一条，已存在时一个字段都不动。
 */
class BuiltinAgentSeederTest {

    private final AgentRepository repository = mock(AgentRepository.class);

    @Test
    @DisplayName("缺则种：出厂身份、档位 low、模型跟随默认、可委派")
    void seedsMissingBuiltinAgent() {
        when(repository.findByBuiltinKey(BuiltinAgentCatalog.BROWSER_CONTROL)).thenReturn(Optional.empty());

        new BuiltinAgentSeeder(repository).run(null);

        ArgumentCaptor<Agent> saved = ArgumentCaptor.forClass(Agent.class);
        verify(repository).save(saved.capture());
        Agent seeded = saved.getValue();
        assertEquals(BuiltinAgentCatalog.BROWSER_CONTROL, seeded.getBuiltinKey(), "内置主键是「不可删」与判重的唯一判据");
        assertEquals(ReasoningEffort.LOW, seeded.getReasoningEffort(), "浏览器操控出厂档位就是 low");
        assertNull(seeded.getModelId(), "出厂不绑定模型：跟随用户当前选中的默认模型");
        assertTrue(seeded.isDelegatable(), "通用子代理必须进可委派目录");
        assertTrue(seeded.enabled());
    }

    @Test
    @DisplayName("已有同键记录时原样保留：用户改过的档位与名字不被出厂值覆盖")
    void existingBuiltinAgentIsLeftUntouched() {
        Agent existing = Agent.builder().id(1L).builtinKey(BuiltinAgentCatalog.BROWSER_CONTROL)
                .name("我的浏览器助手").prompt("我改过的提示词").reasoningEffort(ReasoningEffort.HIGH).build();
        when(repository.findByBuiltinKey(BuiltinAgentCatalog.BROWSER_CONTROL)).thenReturn(Optional.of(existing));

        new BuiltinAgentSeeder(repository).run(null);

        verify(repository, never()).save(any());
        verify(repository, never()).updateById(any());
    }
}
