package com.summit.lx.git.application.port;

import java.util.List;

/**
 * 宿主目录与会话的绑定关系（端口反转）。
 *
 * <p><b>为什么需要这个端口</b>：工作树被移除后，cwd 指向它的会话就失去了工作目录。所以移除前要把这些
 * 会话扫出来交给用户决定，用户同意时随工作树一并清掉。但这条判定不能让 git 模块直接依赖 session
 * 模块的应用服务 —— 端口定义在这里、实现放在 session 侧，清理口径完全复用既有的会话级联删除链路。</p>
 */
public interface CwdSessionPort {

    /**
     * 查该目录下绑定的根会话。
     *
     * @param directory 规范化后的绝对目录路径
     * @return 受影响的根会话摘要，按会话 id 升序；没有会话绑在该目录上时为空
     */
    List<BoundSession> findRootSessionsUnder(String directory);

    /**
     * 只读预检：该目录下任一执行还没走完就抛业务异常，什么都不动。
     *
     * <p>调用方在动手删除目录<b>之前</b>问一次。真正的清理发生在目录已经删掉之后，闸门要是在那时才拦，
     * 工作树没了、会话还在，用户连重试的落点都没有。</p>
     *
     * @param directory 规范化后的绝对目录路径
     * @throws com.summit.lx.shared.exception.ClientException 该目录下仍有执行没走完
     */
    void requireNoUnfinishedUnder(String directory);

    /**
     * 级联删除该目录下的全部会话（含子会话与挂在会话上的侧栏会话）。
     *
     * <p><b>闸门在动手之前</b>：该目录下任一执行还没走完（{@code CREATED} / {@code RUNNING} /
     * {@code SUSPENDED} 挂起待审批）时整批拒绝，抛业务异常，不留半删状态。</p>
     *
     * @param directory 规范化后的绝对目录路径
     * @return 被清掉的根会话数量（子会话与侧栏会话随树带走，不计入）
     * @throws com.summit.lx.shared.exception.ClientException 该目录下仍有执行没走完
     */
    int purgeRootSessionsUnder(String directory);

    /**
     * 受影响会话摘要。
     *
     * @param id    会话 id（雪花 id；交给前端时按字符串传递）
     * @param title 会话名，用于在确认弹窗里指名道姓
     */
    record BoundSession(long id, String title) {
    }
}
