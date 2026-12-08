package com.summit.dp.workflow.application.pending;

import cn.hutool.core.util.IdUtil;
import com.summit.dp.session.application.port.PendingInputProbe;
import com.summit.dp.session.application.port.SessionAttachmentStore;
import com.summit.dp.session.application.port.SessionDraftImageStore;
import com.summit.dp.session.application.port.SessionDraftImageStore.DraftStoredImage;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.utils.UploadRules;
import com.summit.dp.workflow.application.chat.ChatCommand;
import com.summit.dp.workflow.application.chat.ChatDocumentResolver;
import com.summit.dp.workflow.application.chat.ChatInputRules;
import com.summit.dp.workflow.domain.pending.model.PendingAttachment;
import com.summit.dp.workflow.domain.pending.model.PendingTask;
import com.summit.dp.workflow.domain.pending.model.PendingTaskStatus;
import com.summit.dp.workflow.domain.pending.repo.PendingTaskRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Instant;
import java.util.*;

/**
 * 待发送队列的唯一入口：入队、修改、取消、继续、快照。
 *
 * <p><b>DB 是唯一权威</b>：进程内只留两类运行时标记 —— 正在派发的任务 id（快照里的「发送中」）
 * 与「本轮结束后让位自动续跑」的执行序号。它们崩溃即丢正是对的：崩溃后本来就不自动续跑。</p>
 *
 * <p>本类所有方法都自己加锁：调用方另有会话级 {@code control:} 锁，但那是跨模块的编排锁，
 * 不该替队列保证自己的内部一致性。</p>
 */
@Component
public class PendingTaskService implements PendingInputProbe {

    private static final int SESSION_LIMIT = 10;
    private static final int PROCESS_LIMIT = 100;
    /** 暂停原因会显示在面板上，说清「为什么停」和「下一步做什么」。 */
    public static final String PAUSED_BY_STOP = "会话已停止，这条消息已暂停发送";
    public static final String PAUSED_BY_FAILED_TURN = "上一条消息执行失败，这条消息已暂停发送，请确认后继续";

    private final PendingTaskRepository pendingTasks;
    private final PendingAttachmentStore attachments;
    /** 输入长度上限：入队与原地编辑都从这里拦，领域模型不再自己判。 */
    private final ChatInputRules chatInputRules;
    /** 草稿图片：入队只取元数据，文件由附件存储搬进队列目录。 */
    private final SessionDraftImageStore draftImages;
    /** 重排的事务边界：整批重编号必须在同一事务里，本类只负责校验与事件。 */
    private final PendingTaskOrdering ordering;
    /**
     * 队列变化的发布口：只发进程内事件，界面怎么收到（SSE）由 `PendingQueueSseBroadcaster` 决定。
     *
     * <p>必须贴着写操作发、而不是由调用方各自补一句 —— 队列变更有七条路径，漏掉任何一条，
     * 界面就会一直显示一条已经不在库里的排队消息。</p>
     */
    private final ApplicationEventPublisher events;
    /** 文档附件解析器：入队时即固化成自包含文本，派发与重启恢复无需再回查原始附件。 */
    private final ChatDocumentResolver documentResolver;
    /** 会话附件存储：正文入队固化成功后删掉已消费的附件文件。 */
    private final SessionAttachmentStore sessionAttachments;

    @Autowired
    public PendingTaskService(PendingTaskRepository pendingTasks,
                              PendingAttachmentStore attachments,
                              ChatInputRules chatInputRules,
                              SessionDraftImageStore draftImages,
                              PendingTaskOrdering ordering,
                              ApplicationEventPublisher events,
                              ChatDocumentResolver documentResolver,
                              SessionAttachmentStore sessionAttachments) {
        this.pendingTasks = pendingTasks;
        this.attachments = attachments;
        this.chatInputRules = chatInputRules;
        this.draftImages = draftImages;
        this.ordering = ordering;
        this.events = events;
        this.documentResolver = documentResolver;
        this.sessionAttachments = sessionAttachments;
    }

    /** 正在派发的任务 id；不落库，进程崩溃后行回到 PENDING 再被启动流程刷成待确认。 */
    private final Set<Long> claiming = new HashSet<>();
    /** 会话 → 最近一次「让位」的执行序号，取消最后一条时可唤醒它继续续跑。 */
    private final Map<Long, Long> deferred = new HashMap<>();

    /**
     * 入队：附件先落盘再插行，插行失败就把刚写的文件撤掉。
     *
     * <p>待确认 / 失败暂停期间直接拒绝：否则面板会同时出现「待确认」和「排队中」两种状态，
     * 用户不知道点哪个。会话空闲时的直投不经过这里，不受这条限制。</p>
     */
    public synchronized String enqueue(long sessionId, ChatCommand command) {
        throwIf(command == null, "待发送内容不能为空");
        chatInputRules.check(command.input());
        throwIf(command.imageUrl() != null && !command.imageUrl().isEmpty(),
                "待发送队列暂不支持图片地址，请改用上传图片");
        List<DraftStoredImage> drafts = resolveDrafts(sessionId, command.draftImageIds());
        requireQueueOpen(sessionId);

        List<String> attachmentIds = command.attachmentIds();
        ChatDocumentResolver.ResolvedDocuments resolvedDocs = attachmentIds == null || attachmentIds.isEmpty()
                ? new ChatDocumentResolver.ResolvedDocuments(command.input(), List.of())
                : documentResolver.resolve(sessionId, command.input(), attachmentIds);

        long taskId = IdUtil.getSnowflakeNextId();
        List<PendingAttachment> stored = attachments.adopt(sessionId, taskId, drafts);
        PendingTask task = PendingTask.enqueue(taskId, sessionId, resolvedDocs.text(), stored,
                command.modelId(), command.agentId(), command.workspaceId(), command.submitMode(),
                // 幂等键随行落库：派发时原样用作轮次受理键，避免「入过队又落了轮次」的重复消息。
                command.commandId(), Instant.now());
        try {
            pendingTasks.save(task);
        } catch (RuntimeException failure) {
            // 行没进去，磁盘上的文件就再没有引用者，立刻撤掉。
            attachments.deleteTask(sessionId, taskId);
            throw failure;
        }
        consumeSessionAttachments(sessionId, resolvedDocs.consumedAttachmentIds());
        notifyChanged(sessionId);
        return String.valueOf(taskId);
    }

    @Override
    public synchronized boolean hasPending(long sessionId) {
        return pendingTasks.existsBySession(sessionId);
    }

    public synchronized PendingTaskSnapshot snapshot(long sessionId) {
        List<PendingTask> tasks = pendingTasks.findBySession(sessionId);
        if (tasks.isEmpty()) {
            return new PendingTaskSnapshot(false, null, List.of());
        }
        List<PendingTaskSnapshot.Entry> entries = new ArrayList<>(tasks.size());
        PendingTask paused = null;
        for (PendingTask task : tasks) {
            if (paused == null && task.getStatus() == PendingTaskStatus.PAUSED) {
                paused = task;
            }
            entries.add(new PendingTaskSnapshot.Entry(String.valueOf(task.getId()), task.getInput(),
                    claiming.contains(task.getId()),
                    task.getAttachments().stream()
                            .map(attachment -> new PendingTaskSnapshot.Attachment(attachment.id(), attachment.name()))
                            .toList(),
                    task.getStatus().name()));
        }
        return new PendingTaskSnapshot(paused != null, paused == null ? null : paused.getFailure(),
                List.copyOf(entries));
    }

    /** 撤销一条：先删行再删文件（文件删失败只是垃圾，行留着才是错）。队列空了返回可唤醒的执行序号。 */
    public synchronized Long cancel(long sessionId, String pendingId) {
        long taskId = parseTaskId(pendingId);
        throwIf(claiming.contains(taskId), "这条消息正在发送");
        PendingTask task = pendingTasks.findById(taskId)
                .orElseThrow(() -> new ClientException("待发送消息不存在或已发送"));
        
        pendingTasks.delete(task);
        attachments.deleteTask(sessionId, taskId);
        notifyChanged(sessionId);
        return pendingTasks.existsBySession(sessionId) ? null : deferred.remove(sessionId);
    }

    /** 用户点「继续」：待确认或失败暂停的那条回到可派发状态。 */
    public synchronized void confirm(long sessionId, String pendingId) {
        PendingTask task = requireTask(sessionId, pendingId);
        task.resume(Instant.now());
        pendingTasks.updateById(task);
        notifyChanged(sessionId);
    }

    /**
     * 读一条排队附件的字节：缩略图与「回填编辑」共用。
     *
     * <p>必须校验附件确实属于该会话的该条任务 —— 附件 id 是可猜的十六位串，
     * 不校验就能拿别的会话的图片地址。
     */
    public synchronized PendingAttachmentContent readAttachment(long sessionId, String pendingId,
                                                                 String attachmentId) {
        PendingTask task = requireTask(sessionId, pendingId);
        PendingAttachment attachment = task.getAttachments().stream()
                .filter(item -> item.id().equals(attachmentId))
                .findFirst()
                .orElseThrow(() -> new ClientException("待发送图片不存在或已发送"));
        return new PendingAttachmentContent(attachment.name(), attachment.mime(),
                attachments.read(attachment));
    }

    /**
     * 原地修改：文本可改、已上传的图可保留、也可再补新图与新文档附件；模型 / 执行体 / 计划模式整笔覆盖。
     *
     * <p>顺序不能反：新文件先落盘、库更新成功、最后才删被过滤掉的旧文件。
     * 反过来做一旦库更新失败，用户就永久丢了那几张还能用的图。</p>
     */
    public synchronized void update(long sessionId, String pendingId, PendingTaskUpdate update) {
        throwIf(update == null, "待发送内容不能为空");
        PendingTask task = requireTask(sessionId, pendingId);
        throwIf(claiming.contains(task.getId()), "这条消息正在发送");

        List<PendingAttachment> existing = task.getAttachments();
        List<String> keepAttachmentIds = update.keepAttachmentIds();
        List<PendingAttachment> kept = keepAttachmentIds == null ? existing : existing.stream()
                .filter(attachment -> keepAttachmentIds.contains(attachment.id()))
                .toList();
        List<PendingUpload> uploads = toUploads(update.images());
        List<PendingAttachment> stored = attachments.store(sessionId, task.getId(), uploads);

        List<PendingAttachment> merged = new ArrayList<>(kept);
        merged.addAll(stored);
        String requestedInput = update.input();
        String nextInput = requestedInput == null || requestedInput.isBlank() ? task.getInput() : requestedInput;
        // 编辑态新 @ 的文档附件：正文在这里并入，队列行仍是自包含文本，派发与重启恢复无需回查附件。
        ChatDocumentResolver.ResolvedDocuments appendedDocs = appendDocumentTexts(sessionId, nextInput, update.attachmentIds());
        nextInput = appendedDocs.text();
        throwIf(nextInput == null || nextInput.isBlank(), "待发送内容不能为空");
        chatInputRules.check(nextInput);

        Instant now = Instant.now();
        task.changeInput(nextInput, now);
        task.changeAttachments(merged, now);
        task.changeMode(update.mode(), now);
        task.changeModel(update.modelId(), now);
        task.changeAgent(update.agentId(), now);
        try {
            pendingTasks.updateEditable(task);
        } catch (RuntimeException failure) {
            // 库没更新成功：这次新写的文件与任务行不再对应，撤掉，旧集合保持原样。
            attachments.deleteAttachments(sessionId, task.getId(),
                    stored.stream().map(PendingAttachment::id).toList());
            throw failure;
        }

        if (keepAttachmentIds != null) {
            List<String> removed = existing.stream()
                    .filter(attachment -> !keepAttachmentIds.contains(attachment.id()))
                    .map(PendingAttachment::id)
                    .toList();
            if (!removed.isEmpty()) {
                attachments.deleteAttachments(sessionId, task.getId(), removed);
            }
        }
        consumeSessionAttachments(sessionId, appendedDocs.consumedAttachmentIds());
        notifyChanged(sessionId);
    }

    /**
     * 把编辑态新引用的文档附件正文并入待发送正文，并返还已内联消费、可删除的附件标识。
     *
     * <p>顺序与入队一致：正文先并入并随任务行落库，落库成功后才删非 PDF 附件；PDF 原件保留供后续分页读取。</p>
     */
    private ChatDocumentResolver.ResolvedDocuments appendDocumentTexts(long sessionId, String input,
                                                                     List<String> attachmentIds) {
        if (attachmentIds == null || attachmentIds.isEmpty()) {
            return new ChatDocumentResolver.ResolvedDocuments(input, List.of());
        }
        return documentResolver.resolve(sessionId, input, attachmentIds);
    }

    /** 正文已随任务行落库：本轮消费掉的会话附件不再被任何地方引用，删文件回收磁盘。 */
    private void consumeSessionAttachments(long sessionId, List<String> attachmentIds) {
        if (attachmentIds != null && !attachmentIds.isEmpty()) {
            sessionAttachments.delete(sessionId, attachmentIds);
        }
    }

    /**
     * 重排：入参是本会话队列的<b>全量 id 顺序</b>，不是「插到某条之前」。
     *
     * <p>全量列表的校验（缺 id / 多 id / 重复 id / 拿别会话的 id 凑数，一律拒绝）比相对位置好守：
     * 相对位置要算偏移，还要处理「目标那条刚好被派发掉了」的空档，最后仍然要回落到一次全量写入。
     * 客户端列表过期就报「队列已变化」，前端会立刻回查真实顺序，用户再拖一次即可。</p>
     *
     * <p>存在待确认 / 暂停的行时直接拒绝：队头门禁的语义是「用户没处理这条之前，后面的消息不许发」，
     * 允许把暂停项挪到后面就等于给这条门禁开后门。此刻界面该做的是继续或撤销。</p>
     */
    public synchronized void reorder(long sessionId, List<String> orderedIds) {
        List<PendingTask> tasks = pendingTasks.findBySession(sessionId);
        throwIf(tasks.isEmpty(), "待发送队列为空");
        List<Long> ids = orderedIds == null ? List.of() : orderedIds.stream().map(this::parseTaskId).toList();
        boolean sameQueue = ids.size() == tasks.size()
                && new HashSet<>(ids).size() == ids.size()
                && tasks.stream().allMatch(task -> ids.contains(task.getId()));
        throwIf(!sameQueue, "队列已变化，请重新调整顺序");
        throwIf(tasks.stream().anyMatch(task -> !task.dispatchable()),
                "队列里有待确认或已暂停的消息，请先继续或撤销后再调整顺序");
        throwIf(tasks.stream().anyMatch(task -> claiming.contains(task.getId())),
                "有消息正在发送，请稍后再调整顺序");

        List<Long> current = tasks.stream().map(PendingTask::getId).toList();
        if (current.equals(ids)) {
            return;
        }
        ordering.apply(sessionId, ids);
        notifyChanged(sessionId);
    }

    /** 会话被停止：队头暂停，整队随之停摆（派发只认队头，见 {@link PendingTaskRepository#findDispatchableHead}）。 */
    public synchronized void pauseForStop(long sessionId) {
        pauseHead(sessionId, PAUSED_BY_STOP);
    }

    /**
     * 上一轮执行失败：队头暂停，等用户看清楚原因再决定是否继续。
     *
     * <p>失败不是「可以往下走」的事实 —— 用户还没看到失败原因，排在这条后面的输入
     * 不该自己发出去。复活只有两条路：点单条「继续」或队列级「继续」。</p>
     */
    public synchronized void pauseForFailedTurn(long sessionId) {
        pauseHead(sessionId, PAUSED_BY_FAILED_TURN);
    }

    /** 重复暂停由领域层吞掉（{@link PendingTask#pause} 只对 PENDING 生效），已有原因不会被覆盖。 */
    private void pauseHead(long sessionId, String reason) {
        PendingTask head = head(sessionId);
        if (head == null) {
            return;
        }
        head.pause(reason, Instant.now());
        pendingTasks.updateById(head);
        notifyChanged(sessionId);
    }

    /** 队列级恢复：把队头那条失败 / 待确认的任务放回 PENDING，整队随之复活。 */
    public synchronized void resume(long sessionId) {
        PendingTask head = head(sessionId);
        if (head == null || head.dispatchable()) {
            return;
        }
        head.resume(Instant.now());
        pendingTasks.updateById(head);
        notifyChanged(sessionId);
    }

    /**
     * 立即发送的前置判据：队头存在且可派发。
     *
     * <p>调用方要据此决定「要不要取消正在跑的那一轮」—— 队头若已被派发掉或停在待确认，
     * 取消只会白白打断一轮，什么都接不上。这里不认领（不动 {@code claiming}），
     * 真正的认领仍由派发器在 {@code control:} 锁内完成。</p>
     */
    public synchronized boolean hasDispatchableHead(long sessionId) {
        return pendingTasks.findDispatchableHead(sessionId).isPresent();
    }

    /** 认领队头任务；队头不可派发就返回空（整队等用户处理）。认领只影响快照展示，不落库。 */
    public synchronized Optional<PendingTask> claim(long sessionId) {
        Optional<PendingTask> task = pendingTasks.findDispatchableHead(sessionId);
        task.ifPresent(claimed -> claiming.add(claimed.getId()));
        return task;
    }

    /** 派发结束（成功或失败）都要放开认领标记。 */
    public synchronized void released(long taskId) {
        claiming.remove(taskId);
    }

    public synchronized void fail(long sessionId, long taskId, String reason) {
        Optional<PendingTask> found = pendingTasks.findById(taskId);
        if (found.isEmpty()) {
            return;
        }
        PendingTask task = found.get();
        task.fail(reason, Instant.now());
        pendingTasks.updateById(task);
        notifyChanged(sessionId);
    }

    /** 会话删除：行与磁盘一起清。 */
    public synchronized void clear(long sessionId) {
        pendingTasks.deleteBySession(sessionId);
        attachments.deleteSession(sessionId);
        notifyChanged(sessionId);
    }

    /** 让位判据：还有待发送任务时，邮件续跑必须等用户先处理完。 */
    public synchronized boolean deferAutomatic(long sessionId, long executionId) {
        if (!pendingTasks.existsBySession(sessionId)) {
            return false;
        }
        deferred.merge(sessionId, executionId, Math::max);
        return true;
    }

    public synchronized List<Long> dispatchableSessions() {
        return pendingTasks.findDispatchableSessions();
    }

    private void requireQueueOpen(long sessionId) {
        List<PendingTask> tasks = pendingTasks.findBySession(sessionId);
        for (PendingTask task : tasks) {
            if (task.getStatus() == PendingTaskStatus.AWAITING_CONFIRM) {
                throw new ClientException("该会话有上次未发送的消息，请先继续或撤销");
            }
            if (task.getStatus() == PendingTaskStatus.PAUSED) {
                throw new ClientException("该会话有待发送消息发送失败，请先继续或撤销");
            }
        }
        throwIf(tasks.size() >= SESSION_LIMIT, "当前会话最多可以排队 " + SESSION_LIMIT + " 条消息");
        throwIf(pendingTasks.countAll() >= PROCESS_LIMIT, "待发送队列已满，请稍后再试");
    }

    private PendingTask requireTask(long sessionId, String pendingId) {
        PendingTask task = pendingTasks.findById(parseTaskId(pendingId))
                .orElseThrow(() -> new ClientException("待发送消息不存在或已发送"));
        throwIf(task.getSessionId() != sessionId, "待发送消息不属于该会话");
        return task;
    }

    /** 队列真正意义上的队头（顺序最前的一条），不管它是什么状态。 */
    private PendingTask head(long sessionId) {
        return pendingTasks.findBySession(sessionId).stream().findFirst().orElse(null);
    }

    /**
     * 草稿图片的元数据：入队只搬文件，不重读字节。
     *
     * <p>失效（已被发送或清理）直接拒绝：队列里的任务派发时还要读这些文件，
     * 放一条「注定读不到图」的任务进来，用户只会在派发时才看到失败。</p>
     */
    private List<DraftStoredImage> resolveDrafts(long sessionId, List<String> draftImageIds) {
        if (draftImageIds == null || draftImageIds.isEmpty()) {
            return List.of();
        }
        List<String> ids = draftImageIds.stream()
                .filter(id -> id != null && !id.isBlank())
                .toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        UploadRules.ensureImageCount(ids.size());
        List<DraftStoredImage> drafts = new ArrayList<>(ids.size());
        for (String imageId : ids) {
            drafts.add(draftImages.find(sessionId, imageId)
                    .orElseThrow(() -> new ClientException("图片已失效，请重新上传")));
        }
        return drafts;
    }

    /** 上传内容先读成字节：请求一结束 {@code MultipartFile} 就失效了。 */
    private List<PendingUpload> toUploads(List<MultipartFile> files) {
        if (files == null || files.isEmpty()) {
            return List.of();
        }
        List<PendingUpload> uploads = new ArrayList<>();
        for (MultipartFile file : files) {
            if (file == null || file.isEmpty()) {
                continue;
            }
            String mime = UploadRules.requireImageMime(file.getContentType());
            try {
                uploads.add(new PendingUpload(file.getOriginalFilename(), mime, file.getBytes()));
            } catch (IOException failure) {
                throw new ClientException("读取上传图片失败");
            }
        }
        UploadRules.ensureImageCount(uploads.size());
        return uploads;
    }

    /** 只有写成功才通知：回查读的是数据库，行没变就没有可通知的变化。 */
    private void notifyChanged(long sessionId) {
        events.publishEvent(new PendingQueueChanged(sessionId));
    }

    private long parseTaskId(String pendingId) {
        try {
            return Long.parseLong(pendingId);
        } catch (NumberFormatException invalid) {
            throw new ClientException("待发送消息标识不合法: " + pendingId);
        }
    }

    private void throwIf(boolean condition, String err) {
        if (condition) {
            throw new ClientException(err);
        }
    }
}
