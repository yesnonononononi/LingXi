package com.summit.dp.session.application.port;

import com.summit.dp.session.domain.model.SessionDraft;
import com.summit.dp.session.domain.model.SessionDraftImage;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 会话草稿的落盘端口。
 *
 * <p><b>为什么落文件不落库</b>：草稿是用户每敲几个字就可能整笔重写的小文本，写进 H2 的 CLOB 等于
 * 每次新增一条 LOB 记录，MVStore 从不回退文件，库体积只涨不落。文件用固定名原子替换，
 * 写一百次磁盘上也只有一个文件。</p>
 *
 * <p><b>为什么不做周期保存</b>：用户明确接受崩溃时丢掉未发出的草稿。定时器只会换来
 * 「后台一直在写盘」与一堆难以复现的竞态。</p>
 */
public interface SessionDraftStore {

    /**
     * 读一份草稿。
     *
     * <p>文件不存在、内容损坏、会话标识不合法一律返回 {@link Optional#empty()}：
     * 草稿坏了不能阻塞用户切换会话，最差结果是输入框空着。</p>
     *
     * @param sessionId 会话 id
     * @return 草稿；没有可读草稿时为空
     */
    Optional<SessionDraft> read(long sessionId);

    /**
     * 整笔覆盖写入（固定文件名 + 临时文件原子改名）。
     *
     * <p>正文为空且没有图片时等价于清空：直接删文件，不留一个空壳。</p>
     *
     * @param sessionId 会话 id
     * @param text      正文；null 按空串处理
     * @param images    图片引用；null 按空列表处理
     * @throws com.summit.dp.shared.exception.ClientException 正文超过配置上限（此时不落盘）
     */
    void write(long sessionId, String text, List<SessionDraftImage> images);

    /**
     * 删除这些会话的草稿文件（会话删除后调用）。
     *
     * <p>删不掉只记日志：会话行已经没了，残留文件由孤儿清扫带走。</p>
     *
     * @param sessionIds 会话 id；空入参直接返回
     */
    void delete(Collection<Long> sessionIds);

    /**
     * 列出磁盘上留有草稿文件的会话 id。
     *
     * <p>孤儿清扫用它枚举候选：文件名（去掉 {@code .json}）不是数字的一律跳过。</p>
     *
     * @param limit 单批上限
     * @return 会话 id 列表
     */
    List<Long> listSessionIds(int limit);

    /**
     * 删除某个会话的草稿文件，**但只在文件已经静止时**（孤儿清扫用，不在会话删除路径上）。
     *
     * <p>文件比 {@code idleBefore} 更新说明可能正在写，这一轮跳过 —— 等一轮的成本只是晚些回收。</p>
     *
     * @param sessionId  会话 id
     * @param idleBefore 静止时间线（早于它才算静止）
     * @return 是否真的删掉了文件
     */
    boolean deleteIdle(long sessionId, Instant idleBefore);
}
