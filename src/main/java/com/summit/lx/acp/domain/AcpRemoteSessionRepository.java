package com.summit.lx.acp.domain;

import java.util.Collection;
import java.util.Optional;

/** 外部 ACP 远端会话绑定的持久化口。 */
public interface AcpRemoteSessionRepository {

    /** 不落库的实现：等价于「每个会话都还没建立过远端会话」，供用例与无存储场景使用。 */
    AcpRemoteSessionRepository NONE = new AcpRemoteSessionRepository() {
        @Override
        public Optional<AcpRemoteSession> find(long ownerSessionId, String peerKey) {
            return Optional.empty();
        }

        @Override
        public void save(AcpRemoteSession session) {
        }

        @Override
        public void delete(long ownerSessionId, String peerKey) {
        }

        @Override
        public void deleteByPeerKey(String peerKey) {
        }

        @Override
        public void deleteByOwnerSessionIds(Collection<Long> ownerSessionIds) {
        }
    };

    /**
     * 读某个会话对某个节点的远端会话绑定。
     *
     * @param ownerSessionId 会话归属（根会话或子会话）
     * @param peerKey        外部 ACP 节点标识
     * @return 绑定；从未建立过远端会话时为空
     */
    Optional<AcpRemoteSession> find(long ownerSessionId, String peerKey);

    /** 写入或覆盖同一 (会话, 节点) 的绑定。 */
    void save(AcpRemoteSession session);

    /** 作废单个 (会话, 节点) 的绑定：远端会话已确认续不上，留着只会在下一轮重复命中。 */
    void delete(long ownerSessionId, String peerKey);

    /** 节点被停用或删除：它名下的绑定不再可达。 */
    void deleteByPeerKey(String peerKey);

    /** 会话被清理：它名下所有节点的绑定一并回收。 */
    void deleteByOwnerSessionIds(Collection<Long> ownerSessionIds);
}
