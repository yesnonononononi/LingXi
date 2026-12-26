package com.summit.lx.workflow.application.runtime;

import com.summit.lx.agent.domain.model.AgentKind;

import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 基于 {@link AgentKind} 的通用策略路由器底座。
 *
 * <p>在装配期完成注册与冲突检查（同一 {@link AgentKind} 只允许被一个策略承接），
 * 运行期按枚举常数时间分发，并对外暴露去重后的策略全集供控制面广播使用。</p>
 *
 * @param <S> 具体链路的策略接口类型
 */
public class AgentKindStrategyRouter<S extends AgentKindStrategy> {

    private final String roleName;
    private final Map<AgentKind, S> byKind;
    private final Set<S> uniqueStrategies;

    public AgentKindStrategyRouter(String roleName, List<S> strategies) {
        this.roleName = roleName;
        EnumMap<AgentKind, S> map = new EnumMap<>(AgentKind.class);
        LinkedHashSet<S> unique = new LinkedHashSet<>();
        for (S strategy : strategies) {
            Set<AgentKind> kinds = strategy.supportedKinds();
            if (kinds == null || kinds.isEmpty()) {
                throw new IllegalStateException(this.roleName + "声明的 supportedKinds 不能为空: "
                        + strategy.getClass().getName());
            }
            for (AgentKind kind : kinds) {
                if (kind == null) {
                    throw new IllegalStateException(this.roleName + "包含空的 AgentKind: "
                            + strategy.getClass().getName());
                }
                S existing = map.putIfAbsent(kind, strategy);
                if (existing != null) {
                    throw new IllegalStateException(this.roleName + "存在重复注册: kind=" + kind
                            + ", existing=" + existing.getClass().getName()
                            + ", duplicate=" + strategy.getClass().getName());
                }
            }
            unique.add(strategy);
        }
        this.byKind = Collections.unmodifiableMap(map);
        this.uniqueStrategies = Collections.unmodifiableSet(unique);
    }

    /** 按分类解析策略，缺省分类按 {@link AgentKind#CUSTOM} 兜底；未注册时明确失败。 */
    public S require(AgentKind kind) {
        AgentKind effective = effectiveKind(kind);
        S strategy = byKind.get(effective);
        if (strategy == null) {
            throw new IllegalStateException(roleName + "未就绪: kind=" + effective);
        }
        return strategy;
    }

    /** 按分类查找已注册策略，未注册时返回空。 */
    public Optional<S> find(AgentKind kind) {
        return Optional.ofNullable(byKind.get(effectiveKind(kind)));
    }

    /** 返回去重后的全部已注册策略，用于取消/清理等需要广播到各类运行时的控制操作。 */
    public Collection<S> allStrategies() {
        return uniqueStrategies;
    }

    private static AgentKind effectiveKind(AgentKind kind) {
        return kind == null ? AgentKind.CUSTOM : kind;
    }
}
