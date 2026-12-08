package com.summit.dp.session.application.port;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * 草稿图片的落盘端口：上传即落盘，发送时才读字节。
 *
 * <p><b>为什么不走草稿 JSON</b>：草稿文件每次输入都整笔重写，把几 MB 的 base64 塞进去等于
 * 每敲一个字就写一次图片。图片单独成文件，草稿里只留 {@code id/name}。</p>
 *
 * <p><b>生命周期到「发送」为止</b>：直接发送在受理事务提交后整目录删；入队则把文件搬进
 * 队列附件目录（同盘改名，字节不再搬一遍）。</p>
 */
public interface SessionDraftImageStore {

    /**
     * 落一张草稿图片。
     *
     * @param sessionId    会话 id
     * @param mime         MIME（必须是白名单内的图片格式）
     * @param originalName 原始文件名，仅用于展示；为空时用落盘文件名
     * @param data         图片字节
     * @return 落盘回执（标识、展示名、MIME、字节数）
     */
    DraftStoredImage store(long sessionId, String mime, String originalName, byte[] data);

    /** 读一张草稿图片的字节；不存在（已被发送/清理）时返回空。 */
    Optional<DraftImageContent> read(long sessionId, String imageId);

    /** 按标识取元数据（不读字节）：入队搬文件前要用它的展示名与 MIME。 */
    Optional<DraftStoredImage> find(long sessionId, String imageId);

    /** 列出该会话现有的草稿图片（上传时的张数上限按它计算）。 */
    List<DraftStoredImage> list(long sessionId);

    /**
     * 把某张草稿图片搬进另一个目录（入队路径用，同盘改名）。
     *
     * @param sessionId 会话 id
     * @param imageId   图片标识
     * @param targetDir 目标目录（不存在会自动创建）
     * @return 搬好之后的新位置；图片不存在时为空
     */
    Optional<Path> moveTo(long sessionId, String imageId, Path targetDir);

    /**
     * 删掉一张草稿图片（用户从输入区移除）。
     *
     * <p><b>必须真的删字节</b>：上传张数上限数的是本目录里的文件，只在界面上移除会让
     * 额度被孤儿字节一直占着，用户删完图再传就被「已达上限」挡下来。</p>
     *
     * @param sessionId 会话 id
     * @param imageId   图片标识
     * @return 是否真的删掉了（图片本来就不在时返回 false，不当作错误）
     */
    boolean delete(long sessionId, String imageId);

    /** 删掉该会话的全部草稿图片（发送成功、会话删除）；删不掉只记日志。 */
    void deleteSession(long sessionId);

    /** 落盘/列表用的图片元数据，不含字节。 */
    record DraftStoredImage(String id, String name, String mime, long size) {
    }

    /** 读取结果：字节 + MIME（读取接口要按它回 Content-Type）。 */
    record DraftImageContent(String id, String mime, byte[] data) {
    }
}
