package com.summit.dp.session.application.service;

import com.summit.dp.agent.domain.repository.AgentRepository;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.user_configs.domain.model.UserConfig;
import com.summit.dp.user_configs.domain.repository.UserConfigRepository;
import com.summit.dp.user_configs.infrastructure.fs.SettingsLegacyAgentDefault;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * 启动期一次性迁移：把旧版 {@code settings.json} 的全局默认 Agent 搬到存量会话行。
 *
 * <p><b>为什么必须在启动期做</b>：读侧已改读会话列（{@code RequestPreparer#resolveBinding}），
 * 存量会话的列还是空的，不同步迁移就会让「昨天选中的那个 Agent」在升级后凭空消失。
 * 读侧读不到 {@code settings.json} 的历史值，SQL 也读不到，所以只能由应用层搬一次。</p>
 *
 * <p><b>时机</b>：{@link ApplicationReadyEvent} + {@code @Order(50)} —— 建库脚本跑完之后、
 * 任何会唤醒执行的重启收尾（{@code @Order(100)} 起）之前：否则末态恢复会带着「无 Agent」的
 * 快照先跑起来。</p>
 *
 * <p><b>只搬 {@code agentId} 这一项</b>：审批档位不是会话级的（它是全局设置
 * {@code user_configs.permissionMode}，本类既不读也不消费它）；发送意图没有历史值。</p>
 *
 * <p><b>幂等判据 / 谁置位 / 谁清除</b>：完成判据就是「{@code settings.json} 里不再有 {@code agentId} 键」；
 * 置位方是下面的回填（列上带谓词的批量 UPDATE，只填空列），清除方是
 * {@link UserConfigRepository} 重写设置文件（PO 已无该字段，写回即消费）。
 * 清不掉时键仍在 → 下次启动重试（每次启动只试一次，不做进程内循环）；期间照常可用：
 * 没迁到的会话按「无 Agent」跑，用户随手在会话里就能选回来。</p>
 *
 * <p><b>失败不抛出</b>：迁移不是启动硬门槛，抛出会让应用起不来。恢复路径天然存在
 * （键还在 → 下次启动重试；用户也可手动选择），所以这里只记日志。</p>
 */
@Slf4j
@Component
@Order(50)
@RequiredArgsConstructor
public class SessionExecutionBindingBackfill implements ApplicationListener<ApplicationReadyEvent> {

    private final SettingsLegacyAgentDefault legacyDefaults;
    private final AgentRepository agentRepository;
    private final SessionRepository sessionRepository;
    private final UserConfigRepository userConfigRepository;

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        try {
            Optional<SettingsLegacyAgentDefault.LegacyAgentDefault> legacy = legacyDefaults.read();
            if (legacy.isEmpty()) {
                // 键已被消费：本次启动零数据库 IO。
                return;
            }
            Long agentId = existingAgentId(legacy.get().agentId());
            sessionRepository.backfillExecutorAgent(agentId);
            consumeLegacyKey();
            log.info("已把旧版默认 Agent 回填到存量会话: agentId={}", agentId);
        } catch (RuntimeException failure) {
            log.error("存量会话执行体回填失败：旧键仍在设置文件里，下次启动会重试", failure);
        }
    }

    /**
     * 旧默认 Agent 是否还写进会话列。
     *
     * <p>Agent 已被删掉时不写：写进去就是一条「一开口就报未找到指定 Agent」的会话，
     * 留空等于「无 Agent」，用户随时能再选一个。</p>
     */
    private Long existingAgentId(Long agentId) {
        if (agentId == null) {
            return null;
        }
        if (agentRepository.findById(agentId).isEmpty()) {
            log.warn("旧版默认 Agent 已不存在，不写入会话执行体: agentId={}", agentId);
            return null;
        }
        return agentId;
    }

    /**
     * 消费掉设置文件里的旧 {@code agentId} 键。
     *
     * <p>经仓储重写（而不是手工改文本）：{@code UserConfigPO} 已没有该字段，写回即消失；
     * {@code modelId}/{@code permissionMode} 等其它键由仓储序列化原样保留。</p>
     *
     * <p>写在回填之后：写文件失败时库里的值已经落下（下次重试的 UPDATE 带列谓词，不覆盖），
     * 键仍在 → 下次启动重试的只是这一步。</p>
     */
    private void consumeLegacyKey() {
        Optional<UserConfig> current = userConfigRepository.findSingleton();
        if (current.isEmpty()) {
            // 文件里连设置行都没有却带着旧键，只能是空数组/异常形状：无行可重写，留给人工处置。
            log.warn("设置文件里没有配置行，跳过清除旧键");
            return;
        }
        userConfigRepository.updateById(current.get());
    }
}
