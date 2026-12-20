package com.summit.dp.workflow.application.chat;

import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.model.SessionNameRules;
import com.summit.dp.session.domain.model.SessionSource;
import com.summit.dp.session.domain.repo.SessionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 派生子会话的共享建行协作类：把指定来源与归属的子 {@link Session} 落入持久化库。
 *
 * <p>与 {@link SubSessionTurnRecorder}、{@link SessionContextEntity} 同层平级，为团队委派的子执行链路
 * 提供单一建行入口，避免委派链路再去碰会话表的字段拼装。</p>
 */
@Component
@RequiredArgsConstructor
public class ChildSessionCreator {

    private final SessionRepository sessionRepository;

    /**
     * 按给定规格创建一条派生子会话并返回其会话标识。
     *
     * @param spec 子会话建行规格
     * @return 已落库的子会话标识
     */
    public long create(ChildSessionSpec spec) {
        Session subSession = Session.builder()
                .id(spec.id())
                .rootSessionId(spec.rootSessionId() == null ? Session.ROOT_SESSION_ID : spec.rootSessionId())
                .agentId(spec.agentId())
                .externalPeerKey(spec.externalPeerKey())
                .cwd(spec.cwd())
                .source(spec.source() == null ? SessionSource.USER : spec.source())
                .name(SessionNameRules.firstNonBlankName(SessionNameRules.DEFAULT_NAME, spec.name()))
                .build();
        return sessionRepository.saveAndReturnId(subSession);
    }

    /**
     * 子会话建行规格。
     *
     * @param id              预分配的子会话标识（雪花 ID）
     * @param rootSessionId   所属根会话标识；为 {@code null} 时按 {@link Session#ROOT_SESSION_ID} 处理
     * @param cwd             关联工作目录路径，可为空
     * @param agentId         执行该子会话的本地 Agent 标识，可为空
     * @param externalPeerKey 执行该子会话的外部 ACP 节点标识，与 {@code agentId} 互斥，可为空
     * @param source          子会话来源；为 {@code null} 时默认 {@link SessionSource#USER}
     * @param name            子会话展示名；空白时按 {@link SessionNameRules#DEFAULT_NAME} 兜底并截断
     */
    public record ChildSessionSpec(Long id, Long rootSessionId, String cwd,
                                   Long agentId, String externalPeerKey, SessionSource source, String name) {
        public ChildSessionSpec(Long id, Long rootSessionId, String cwd,
                                Long agentId, SessionSource source, String name) {
            this(id, rootSessionId, cwd, agentId, null, source, name);
        }
    }
}
