package com.summit.lx.agent.domain.repository;

import com.summit.ddd.domain.repository.RepositoryTemplate;
import com.summit.lx.agent.domain.model.Agent;
import com.summit.lx.shared.exception.ClientException;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** Agent 领域仓储（生成骨架） */
public interface AgentRepository extends RepositoryTemplate<Agent, Long> {

    /** 按标识集合批量查询（生成骨架，供应用层 queryIn 使用） */
    Collection<Agent> findList(Collection<Long> ids);

    /**
     * 可被委派的通用子代理池：{@code delegatable = TRUE} 的全部 Agent。
     *
     * <p>它只服务「非团队会话的目标目录」与委派目标校验。团队会话的委派目标来自团队名单，
     * 不经过这里 —— 两个来源不能混，否则团队里未标记通用的成员会凭空消失。</p>
     */
    Collection<Agent> findDelegatable();

    /** 按内置主键查出厂自带的 Agent；启动期种子靠它判重。 */
    Optional<Agent> findByBuiltinKey(String builtinKey);

    /** 按外部 ACP 节点标识查外部智能体镜像；同步与启动期对齐靠它判重。 */
    Optional<Agent> findByExternalPeerKey(String peerKey);

    /**
     * 内置默认智能体：未指定执行体的会话由它执行。
     *
     * <p>它由启动期种子随包播种，是「未指定 Agent」唯一的落点；缺失只有播种失败一种可能，
     * 因此直接报错，不回落任何虚构路径。读写两侧都经本方法取它，避免各写一份主键与错误文案。</p>
     */
    default Agent requireDefault() {
        return findByBuiltinKey(Agent.BUILTIN_KEY_DEFAULT)
                .orElseThrow(() -> new ClientException("未找到内置默认智能体：请重启应用以重新播种"));
    }

    /**
     * 按标识集合一次删掉整批记录（单次文件访问）。
     *
     * <p>批量删除唯一入口：逐条 {@code delete} 会为每条重复扫一遍全量列表，
     * 也拿不到「一次改动」的事务语义。</p>
     *
     * @param ids 待删除的标识；空集合直接返回
     */
    void deleteByIds(Collection<Long> ids);

    /**
     * 新增记录并回传生成的标识：新建接口把标识交给调用方，免得调用方按名字去列表里反查（重名即选错人）。
     *
     * <p>标识仍由仓储生成，调用方不预先造 id —— 生成点只有一个。</p>
     *
     * @param agent 待新增的 Agent（{@code id} 为空）
     * @return 落库后的标识
     */
    Long saveReturningId(Agent agent);

    /**
     * 在同一文件锁内按标识批量改基座模型绑定。
     *
     * <p>判存在、判外部与写入必须一次完成：先读后写会把并发期间别人改过的字段用整条旧记录
     * 覆盖回去。任一条不满足就整体失败，不写入任何一条。</p>
     *
     * @param ids     待修改的智能体标识；空集合直接返回空列表
     * @param modelId 目标基座模型标识
     * @return 已修改的智能体，顺序与 {@code ids} 一致
     */
    List<Agent> changeModel(List<Long> ids, Long modelId);
}
