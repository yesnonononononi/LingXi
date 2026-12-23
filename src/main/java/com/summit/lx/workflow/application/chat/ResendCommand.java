package com.summit.lx.workflow.application.chat;

import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Objects;

/**
 * 重发请求：改写一条历史提问后重跑，附件按「保留哪些、新增哪些」表达。
 *
 * <p><b>为什么不复用 {@link ChatCommand}</b>：发送可以带草稿图片、图片地址、文档附件标识与结构化评论，
 * 重发一律不接受 —— 这些字段留在 {@code ChatCommand} 上就只能在运行期逐项拒绝，且每加一个字段都得
 * 记得补一条拒绝分支。本记录里根本没有它们，非法组合在编译期就不存在。</p>
 *
 * <p>附件身份统一是会话附件标识（图片、Office 文档与纯文本同一层）；新增附件走同一个
 * {@code attachment} 文件字段，分类由后端按白名单完成，请求不声明类型。</p>
 *
 * @param messageId         被改写的历史提问（会话消息标识）；重发目标一律由它定位
 * @param sessionId         该消息所属会话
 * @param input             改写后的正文；可为空串（纯附件提问）
 * @param keepAttachmentIds 原提问附件里保留哪些：{@code null} 表示全部保留，
 *                          显式给出（含空列表）表示只保留列出的那些
 * @param attachments       本次新增的附件（图片与文档共用），排在保留的原附件之后
 */
public record ResendCommand(Long messageId, Long sessionId, String input,
                            List<String> keepAttachmentIds, List<MultipartFile> attachments) {

    public ResendCommand {
        // 空串是「显式给出空列表」的唯一表单表达（多值参数传空值），与「字段没传」（null = 全保留）区分。
        keepAttachmentIds = keepAttachmentIds == null ? null : keepAttachmentIds.stream()
                .filter(id -> id != null && !id.isBlank())
                .toList();
        attachments = attachments == null ? List.of() : attachments.stream()
                .filter(Objects::nonNull)
                .toList();
    }
}
