package com.summit.lx.agent.infrastructure.seed;

import com.summit.lx.agent.domain.model.Agent;
import com.summit.lx.agent.domain.repository.AgentRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 出厂 Emoji 头像下线后的存量清理：内置智能体的头像仍等于旧版播种值时清空它。
 *
 * <p><b>为什么必须清存量</b>：头像就是 {@code agents.json} 里的一个字段值，改掉出厂定义
 * 只影响之后新播种的记录；已经播过的那一条还留着旧 Emoji，界面上的默认智能体照旧顶着它。
 * 判据只看「库存值是否等于旧版出厂值」，用户自己另设过的头像原样保留。</p>
 *
 * <p><b>幂等</b>：清空后值不再匹配，下次启动零写入；清不掉时值仍在 → 下次启动重试。
 * 头像只是展示字段，清理失败只记日志、不拦启动，用户随时可在设置里自行改头像。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BuiltinAgentAvatarCleanup implements ApplicationRunner {

    /** 旧版出厂 Emoji 头像：仅当库存头像与之完全相同时才清。 */
    private static final Map<String, String> RETIRED_AVATARS = Map.of(
            Agent.BUILTIN_KEY_DEFAULT, "🤖",
            Agent.BUILTIN_KEY_BROWSER_CONTROL, "🌐");

    private final AgentRepository repository;

    @Override
    public void run(ApplicationArguments args) {
        RETIRED_AVATARS.forEach(this::cleanup);
    }

    private void cleanup(String builtinKey, String retiredAvatar) {
        try {
            repository.findByBuiltinKey(builtinKey)
                    .filter(agent -> retiredAvatar.equals(agent.getAvatar()))
                    .ifPresent(agent -> {
                        agent.changeAvatar("");
                        repository.updateById(agent);
                        log.info("已清理内置智能体的旧版 Emoji 头像: builtinKey={}", builtinKey);
                    });
        } catch (Exception e) {
            log.warn("清理内置智能体旧版 Emoji 头像失败，下次启动会重试: builtinKey={}", builtinKey, e);
        }
    }
}
