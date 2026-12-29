package com.summit.lx.shared.storage;

import java.util.Arrays;
import java.util.List;

/**
 * 数据目录下一级根目录的唯一口径。
 *
 * <p><b>为什么只能有这一份</b>：目录名字面量原先各自散落在各存储实现与批量清空适配器里，结果清空
 * 清单写的是并不存在的 {@code contexts}，真正的 {@code session-context} 从此每一轮都被漏清；
 * 新增一类目录时，写入方与回收方也无法保证同时被想起。</p>
 *
 * <p>生命周期单位写在每个常量的注释里：它决定这棵目录跟着谁走（会话、执行还是定时任务），
 * 也正是「清空所有对话」要不要连目录一起清的判据。</p>
 */
public enum DataDirectoryRoot {

    /** 执行检查点正文 {@code checkpoints/<executionId>/}：跟着执行走。 */
    CHECKPOINTS("checkpoints", true),
    /** 文件编辑基线 {@code file-records/<executionId>/}：跟着执行走。 */
    FILE_RECORDS("file-records", true),
    /** 模型上下文正文与运行中 WAL {@code session-context/<sessionId>/}：跟着会话走。 */
    SESSION_CONTEXT("session-context", true),
    /** 会话图片 {@code images/<sessionId>/}：跟着会话走。 */
    IMAGES("images", true),
    /** 输入框草稿 {@code drafts/<sessionId>.json}：跟着会话走。 */
    DRAFTS("drafts", true),
    /** 会话附件与草稿图片 {@code attachments/<sessionId>/}：跟着会话走。 */
    ATTACHMENTS("attachments", true),
    /** 定时任务图片附件 {@code scheduled-attachments/<taskId>/}：跟着定时任务走，清空对话不碰它。 */
    SCHEDULED_ATTACHMENTS("scheduled-attachments", false),
    /** 本地语音识别模型与运行时 {@code speech-models/}：全局资产，清空对话不碰它。 */
    SPEECH_MODELS("speech-models", false),
    /** lx CLI 前置 Node 运行时 {@code node-runtime/}：全局资产，清空对话不碰它。 */
    NODE_RUNTIME("node-runtime", false),
    /** Git 运行时套件 {@code git-runtime/}：全局资产，清空对话不碰它。 */
    GIT_RUNTIME("git-runtime", false),
    /** 远端部署用、已验签的后端分发包缓存 {@code backend-bundles/}：全局资产，清空对话不碰它。 */
    BACKEND_BUNDLES("backend-bundles", false);

    private final String directoryName;
    private final boolean clearedWithSessions;

    DataDirectoryRoot(String directoryName, boolean clearedWithSessions) {
        this.directoryName = directoryName;
        this.clearedWithSessions = clearedWithSessions;
    }

    /** 数据目录下的子目录名。 */
    public String directoryName() {
        return directoryName;
    }

    /** 「清空所有对话」时是否整棵清空：会话与执行的衍生数据都清，定时任务的不动。 */
    public boolean clearedWithSessions() {
        return clearedWithSessions;
    }

    /** 「清空所有对话」要清空的那些根；只此一份，不再与写入方各抄一遍。 */
    public static List<DataDirectoryRoot> allClearedWithSessions() {
        return Arrays.stream(values()).filter(DataDirectoryRoot::clearedWithSessions).toList();
    }
}
