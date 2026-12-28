-- ------------------------------------------------------------
-- V75：外部 ACP 远端会话绑定（acp_remote_session）
--
-- 为什么落库：远端 sessionId 原先只活在本进程的会话池里。子进程被回收、空闲超时、
--   后端重启之后它就没有了，下一次只能 session/new 拉一张白纸，用户的「继续」等于发给
--   一个没有历史的陌生人。绑定落库后，新进程可以凭它 session/load 续上原会话；
--   续不上时也才知道「这个会话曾经有过历史」，从而走摘要降级而不是静默新建。
--
-- 为什么按 owner_session_id + peer_key 唯一：会话池的复用键就是这个二元组
--   （根会话直连用根会话 id，异步子代理用子会话 id），一个会话对同一节点只可能有一个
--   活跃远端会话。
--
-- 为什么存 cwd：session/load 要求与创建时一致的工作目录；用本轮 cwd 顶替会在用户换了
--   工作目录时加载失败。
--
-- 为什么不在回收子进程时删绑定：绑定表达的是「这个会话曾与该远端会话绑定」，删掉它就
--   失去了「曾经有过历史」这个事实，降级提示也就没机会发出。
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS acp_remote_session (
    id                BIGINT AUTO_INCREMENT PRIMARY KEY,
    owner_session_id  BIGINT        NOT NULL,
    peer_key          VARCHAR(191)  NOT NULL,
    remote_session_id VARCHAR(255)  NOT NULL,
    cwd               VARCHAR(1024),
    updated_at        TIMESTAMP(3)  NOT NULL
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_acp_remote_session_owner_peer
    ON acp_remote_session (owner_session_id, peer_key);
