package com.summit.lx.agent.infrastructure.seed;

import com.summit.lx.agent.domain.model.Agent;
import com.summit.lx.agent.domain.model.AgentKind;
import com.summit.lx.agent.domain.repository.AgentRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.util.ArrayList;

/**
 * 内置智能体的启动期播种：按 {@code builtinKey} 判重，缺则补，已有则原样保留。
 *
 * <p><b>为什么只补不覆盖</b>：播种出来的就是用户的一条普通 Agent 记录，用户改过的名字、模型、
 * 提示词、工具、档位都该留在原地。每次启动覆盖一遍，等于用户改一次丢一次。</p>
 *
 * <p><b>为什么不删</b>：用户把这条记录删掉后下次启动会再补回来，他会以为删除失败。所以删除入口
 * 直接拒绝内置 Agent（只能禁用或改配），「补」也就不会与用户的意图打架。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BuiltinAgentSeeder implements ApplicationRunner {

    private final AgentRepository repository;

    @Override
    public void run(ApplicationArguments args) {
        for (BuiltinAgentCatalog.Definition definition : BuiltinAgentCatalog.definitions()) {
            try {
                seed(definition);
            } catch (Exception e) {
                // 播种失败不拦启动：用户自建的 Agent 仍然可用，下次启动会再补一次。
                log.warn("内置智能体播种失败: builtinKey={}", definition.builtinKey(), e);
            }
        }
    }

    /** 补上缺失的内置记录；已存在的记录一个字段都不动。 */
    private void seed(BuiltinAgentCatalog.Definition definition) {
        if (repository.findByBuiltinKey(definition.builtinKey()).isPresent()) {
            return;
        }
        repository.save(Agent.builder()
                .name(definition.name())
                .description(definition.description())
                .prompt(definition.prompt())
                .toolList(new ArrayList<>(definition.toolList()))
                .requireSkills(new ArrayList<>(definition.requireSkills()))
                // 跟随默认模型时模型标识留空，运行期读设置里的默认模型。
                .modelId(null)
                .followDefaultModel(definition.followDefaultModel())
                .reasoningEffort(definition.reasoningEffort())
                // 出厂档位显式落值：不靠「空值即审批模式」的隐式缺省。
                .permissionMode(definition.permissionMode())
                .delegatable(definition.delegatable())
                .kind(AgentKind.SYSTEM)
                .builtinKey(definition.builtinKey())
                .status(Agent.STATUS_ENABLED)
                .build());
        log.info("已播种内置智能体: builtinKey={}, name={}", definition.builtinKey(), definition.name());
    }
}
