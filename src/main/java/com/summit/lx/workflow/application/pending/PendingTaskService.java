package com.summit.lx.workflow.application.pending;

import cn.hutool.core.util.IdUtil;
import com.summit.lx.session.application.port.PendingInputProbe;
import com.summit.lx.session.application.port.SessionAttachmentStore;
import com.summit.lx.session.application.port.SessionAttachmentStore.AttachmentContent;
import com.summit.lx.session.application.port.SessionAttachmentStore.AttachmentFile;
import com.summit.lx.session.application.port.SessionAttachmentStore.StoredAttachment;
import com.summit.lx.session.application.port.SessionDraftImageStore;
import com.summit.lx.session.application.port.SessionDraftImageStore.DraftImageContent;
import com.summit.lx.session.application.port.SessionDraftImageStore.DraftStoredImage;
import com.summit.lx.session.domain.model.ChatInputSchema;
import com.summit.lx.session.domain.model.MessageAttachment;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.utils.UploadRules;
import com.summit.lx.shared.vo.ChatInputSchemaVO;
import com.summit.lx.shared.vo.MessageAttachmentVO;
import com.summit.lx.workflow.application.chat.ChatCommand;
import com.summit.lx.workflow.application.chat.ChatDocumentResolver;
import com.summit.lx.workflow.application.chat.ChatInputRules;
import com.summit.lx.workflow.application.chat.schema.SchemaImageArchiver;
import com.summit.lx.workflow.domain.pending.model.PendingTask;
import com.summit.lx.workflow.domain.pending.model.PendingTaskStatus;
import com.summit.lx.workflow.domain.pending.repo.PendingTaskRepository;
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
 * <p>队列附件统一接入 {@link SessionAttachmentStore}，{@code PendingTask.attachments} 以单一列表
 * 同时托管图片与文档/文本引用，不再维护独立队列附件目录与双列。</p>
 */
@Component
public class PendingTaskService implements PendingInputProbe {

    private static final int SESSION_LIMIT = 10;
    private static final int PROCESS_LIMIT = 100;
    public static final String PAUSED_BY_STOP = "会话已停止，这条消息已暂停发送";
    public static final String PAUSED_BY_FAILED_TURN = "上一条消息执行失败，这条消息已暂停发送，请确认后继续";

    private final PendingTaskRepository pendingTasks;
    private final ChatInputRules chatInputRules;
    private final SessionDraftImageStore draftImages;
    private final PendingTaskOrdering ordering;
    private final ApplicationEventPublisher events;
    private final ChatDocumentResolver documentResolver;
    private final SessionAttachmentStore sessionAttachments;
    /** 会话行：队列项的执行体与工作空间入队时从会话绑定取，不从请求取。 */
    private final SessionRepository sessionRepository;
    /** 输入 Schema 里的图片引用归档：入队会把草稿目录清理，引用必须先落成会话附件。 */
    private final SchemaImageArchiver schemaArchiver;

    @Autowired
    public PendingTaskService(PendingTaskRepository pendingTasks,
                              ChatInputRules chatInputRules,
                              SessionDraftImageStore draftImages,
                              PendingTaskOrdering ordering,
                              ApplicationEventPublisher events,
                              ChatDocumentResolver documentResolver,
                              SessionAttachmentStore sessionAttachments,
                              SessionRepository sessionRepository) {
        this.pendingTasks = pendingTasks;
        this.chatInputRules = chatInputRules;
        this.draftImages = draftImages;
        this.ordering = ordering;
        this.events = events;
        this.documentResolver = documentResolver;
        this.sessionAttachments = sessionAttachments;
        this.sessionRepository = sessionRepository;
        // 归档器只依赖已注入的两个端口，是无状态组合对象：就地构造，不为它拉长构造链。
        this.schemaArchiver = new SchemaImageArchiver(sessionAttachments, draftImages);
    }

    private final Set<Long> claiming = new HashSet<>();
    private final Map<Long, Long> deferred = new HashMap<>();

    private record LoadedDraftImage(String draftId, String name, String mime, byte[] data) {
    }

    private record UploadedImageFile(String name, String mime, byte[] data) {
    }

    /**
     * 入队：草稿图片转入会话附件目录、文档附件完成校验后随任务一并落库。
     * 入队失败时（任务构造或落库）回滚新写入的图片附件与 Schema 归档附件，成功后清理已消费草稿目录。
     */
    public synchronized String enqueue(long sessionId, ChatCommand command) {
        throwIf(command == null, "待发送内容不能为空");
        // 命令幂等：同一会话内相同 commandId 已在队列中时直接回放原排队标识，避免忙碌期间重试产生重复待发送项。
        String commandId = command.commandId();
        if (commandId != null && !commandId.isBlank()) {
            String normalizedCommandId = commandId.trim();
            for (PendingTask existing : pendingTasks.findBySession(sessionId)) {
                String existingCommandId = existing.getCommandId();
                if (existingCommandId != null && normalizedCommandId.equals(existingCommandId.trim())) {
                    return String.valueOf(existing.getId());
                }
            }
        }
        chatInputRules.check(command.input());
        throwIf(command.imageUrl() != null && !command.imageUrl().isEmpty(),
                "待发送队列暂不支持图片地址，请改用上传图片");
        List<LoadedDraftImage> loadedDrafts = loadDraftImages(sessionId, command.draftImageIds());
        requireQueueOpen(sessionId);

        List<MessageAttachment> imageAcc = new ArrayList<>();
        List<String> documentIdsAcc = new ArrayList<>();
        splitIncomingAttachmentIds(sessionId, command.attachmentIds(), imageAcc, documentIdsAcc);

        // 图片张数一次判完再落盘：草稿图、已有会话图片与 Schema 图片（主图 + 每条评论裁剪图）
        // 共用同一份上限；先存后判会让被拒的入队留下一批孤儿附件。
        UploadRules.ensureImageCount(imageAcc.size() + loadedDrafts.size()
                + PendingTask.schemaImageCount(command.inputSchemas()));

        List<MessageAttachment> newlyStoredImages = new ArrayList<>(loadedDrafts.size());
        for (LoadedDraftImage draft : loadedDrafts) {
            UploadRules.ResolvedAttachmentType type = UploadRules.requireSupportedImage(draft.mime());
            StoredAttachment stored = sessionAttachments.store(sessionId, type, draft.name(), draft.data());
            MessageAttachment attachment = MessageAttachment.fromStored(stored, null);
            newlyStoredImages.add(attachment);
            imageAcc.add(attachment);
        }

        // 输入 Schema 里的草稿图先归档：入队后草稿目录会被整目录清掉，只留草稿标识的 Schema 派发时就读不到图。
        SchemaImageArchiver.ArchivedSchemas archivedSchemas =
                schemaArchiver.archiveDraftReferences(sessionId, command.inputSchemas());

        ChatDocumentResolver.ResolvedDocuments resolvedDocs;
        try {
            resolvedDocs = documentIdsAcc.isEmpty()
                    ? new ChatDocumentResolver.ResolvedDocuments(command.input(), command.input(), List.of())
                    : documentResolver.resolve(sessionId, command.input(), documentIdsAcc);
        } catch (RuntimeException failure) {
            deleteImagesQuietly(sessionId, newlyStoredImages);
            deleteSchemaAttachments(sessionId, archivedSchemas);
            throw failure;
        }

        List<MessageAttachment> allAttachments = mergeAttachments(imageAcc, resolvedDocs.attachments());
        long taskId = IdUtil.getSnowflakeNextId();
        String displayInput = resolvedDocs.displayText() == null ? "" : resolvedDocs.displayText();
        Long queuedAgentId = sessionRepository.findById(sessionId)
                .map(Session::getExecutorAgentId).orElse(null);
        PendingTask task;
        try {
            task = PendingTask.enqueue(taskId, sessionId, displayInput, allAttachments,
                    archivedSchemas.schemas(),
                    queuedAgentId, command.cwd(), command.plan(),
                    command.commandId(), Instant.now());
            pendingTasks.save(task);
        } catch (RuntimeException failure) {
            deleteImagesQuietly(sessionId, newlyStoredImages);
            deleteSchemaAttachments(sessionId, archivedSchemas);
            throw failure;
        }
        if (!loadedDrafts.isEmpty() || archivedSchemas.archivedDrafts()) {
            draftImages.deleteSession(sessionId);
        }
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
            entries.add(new PendingTaskSnapshot.Entry(
                    String.valueOf(task.getId()),
                    task.getInput(),
                    claiming.contains(task.getId()),
                    MessageAttachmentVO.fromList(task.getAttachments()),
                    ChatInputSchemaVO.fromList(task.getInputSchemas(), sessionId),
                    task.getStatus().name()));
        }
        return new PendingTaskSnapshot(paused != null, paused == null ? null : paused.getFailure(),
                List.copyOf(entries));
    }

    /** 撤销一条：先删行，再清理该任务未落库的图片附件（文档附件保留以支持回填复用）。 */
    public synchronized Long cancel(long sessionId, String pendingId) {
        long taskId = parseTaskId(pendingId);
        throwIf(claiming.contains(taskId), "这条消息正在发送");
        PendingTask task = pendingTasks.findById(taskId)
                .orElseThrow(() -> new ClientException("待发送消息不存在或已发送"));

        pendingTasks.delete(task);
        deleteImagesQuietly(sessionId, task.imageAttachments());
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
     * <p>校验附件归属当前任务，避免跨任务或跨会话读取。</p>
     */
    public synchronized PendingAttachmentContent readAttachment(long sessionId, String pendingId,
                                                                 String attachmentId) {
        PendingTask task = requireTask(sessionId, pendingId);
        MessageAttachment attachment = task.getAttachments().stream()
                .filter(item -> item.id().equals(attachmentId))
                .findFirst()
                .orElseThrow(() -> new ClientException("待发送图片不存在或已发送"));
        AttachmentContent content = sessionAttachments.readBytes(sessionId, attachment.id())
                .orElseThrow(() -> new ClientException("待发送图片不存在或已失效"));
        return new PendingAttachmentContent(attachment.name(), content.meta().mime(), content.data());
    }

    /**
     * 原地修改：文本可改、既有附件可按白名单保留、可补新图片与新会话附件，配置项整笔覆盖。
     */
    public synchronized void update(long sessionId, String pendingId, PendingTaskUpdate update) {
        throwIf(update == null, "待发送内容不能为空");
        PendingTask task = requireTask(sessionId, pendingId);
        throwIf(claiming.contains(task.getId()), "这条消息正在发送");

        List<MessageAttachment> existing = task.getAttachments();
        List<String> keepAttachmentIds = update.keepAttachmentIds();
        Set<String> keepSet = keepAttachmentIds == null ? null : nonBlankSet(keepAttachmentIds);
        List<MessageAttachment> kept = keepSet == null ? existing : existing.stream()
                .filter(item -> keepSet.contains(item.id()))
                .toList();

        List<MessageAttachment> imageAcc = new ArrayList<>();
        LinkedHashSet<String> docIdsAcc = new LinkedHashSet<>();
        for (MessageAttachment item : kept) {
            if (item.isImage()) {
                imageAcc.add(item);
            } else {
                docIdsAcc.add(item.id());
            }
        }

        List<String> addedDocIds = new ArrayList<>();
        splitIncomingAttachmentIds(sessionId, update.attachmentIds(), imageAcc, addedDocIds);
        docIdsAcc.addAll(addedDocIds);

        List<UploadedImageFile> uploads = readUploads(update.images());
        List<MessageAttachment> newlyStoredImages = new ArrayList<>(uploads.size());
        for (UploadedImageFile upload : uploads) {
            UploadRules.ResolvedAttachmentType type = UploadRules.requireSupportedImage(upload.mime());
            StoredAttachment stored = sessionAttachments.store(sessionId, type, upload.name(), upload.data());
            MessageAttachment attachment = MessageAttachment.fromStored(stored, null);
            newlyStoredImages.add(attachment);
            imageAcc.add(attachment);
        }

        List<MessageAttachment> dedupedImages = deduplicateById(imageAcc);
        // 输入 Schema 是任务自带的语义内容：图片张数与「内容不能为空」都按同一口径算上它，
        // 与 PendingTask.enqueue / changeInput 同源，避免清空正文的评论任务被拒。
        List<ChatInputSchema> schemas = task.getInputSchemas();
        try {
            UploadRules.ensureImageCount(dedupedImages.size() + PendingTask.schemaImageCount(schemas));
            String requestedInput = update.input();
            String nextInput = requestedInput == null ? task.getInput() : requestedInput.trim();
            ChatDocumentResolver.ResolvedDocuments resolvedDocs = docIdsAcc.isEmpty()
                    ? new ChatDocumentResolver.ResolvedDocuments(nextInput, nextInput, List.of())
                    : documentResolver.resolve(sessionId, nextInput, List.copyOf(docIdsAcc));
            String cleanInput = resolvedDocs.displayText() == null ? "" : resolvedDocs.displayText();
            List<MessageAttachment> merged = mergeAttachments(dedupedImages, resolvedDocs.attachments());
            PendingTask.requireContentPresent(cleanInput, merged, schemas);
            chatInputRules.check(cleanInput);

            Instant now = Instant.now();
            task.changeAttachments(merged, now);
            task.changeInput(cleanInput, now);
            task.changePlan(update.plan(), now);
            task.changeAgent(update.agentId(), now);
            pendingTasks.updateEditable(task);
        } catch (RuntimeException failure) {
            deleteImagesQuietly(sessionId, newlyStoredImages);
            throw failure;
        }

        if (keepSet != null) {
            List<MessageAttachment> removedImages = existing.stream()
                    .filter(MessageAttachment::isImage)
                    .filter(item -> !keepSet.contains(item.id()))
                    .toList();
            deleteImagesQuietly(sessionId, removedImages);
        }
        notifyChanged(sessionId);
    }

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

    public synchronized void pauseForStop(long sessionId) {
        pauseHead(sessionId, PAUSED_BY_STOP);
    }

    public synchronized void pauseForFailedTurn(long sessionId) {
        pauseHead(sessionId, PAUSED_BY_FAILED_TURN);
    }

    private void pauseHead(long sessionId, String reason) {
        PendingTask head = head(sessionId);
        if (head == null) {
            return;
        }
        head.pause(reason, Instant.now());
        pendingTasks.updateById(head);
        notifyChanged(sessionId);
    }

    public synchronized void resume(long sessionId) {
        PendingTask head = head(sessionId);
        if (head == null || head.dispatchable()) {
            return;
        }
        head.resume(Instant.now());
        pendingTasks.updateById(head);
        notifyChanged(sessionId);
    }

    public synchronized boolean hasDispatchableHead(long sessionId) {
        return pendingTasks.findDispatchableHead(sessionId).isPresent();
    }

    public synchronized Optional<PendingTask> claim(long sessionId) {
        Optional<PendingTask> task = pendingTasks.findDispatchableHead(sessionId);
        task.ifPresent(claimed -> claiming.add(claimed.getId()));
        return task;
    }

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

    /** 清理指定会话下全部排队任务及其未落库的图片附件。 */
    public synchronized void clear(long sessionId) {
        List<PendingTask> existing = pendingTasks.findBySession(sessionId);
        List<MessageAttachment> pendingImages = existing.stream()
                .flatMap(task -> task.imageAttachments().stream())
                .toList();
        pendingTasks.deleteBySession(sessionId);
        deleteImagesQuietly(sessionId, pendingImages);
        notifyChanged(sessionId);
    }

    /** 清理单个任务的未落库图片附件（幂等丢弃未受理任务时调用）。 */
    public synchronized void discardTaskImages(long sessionId, PendingTask task) {
        if (task != null) {
            deleteImagesQuietly(sessionId, task.imageAttachments());
        }
    }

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

    private void splitIncomingAttachmentIds(long sessionId, List<String> attachmentIds,
                                            List<MessageAttachment> imageAcc, List<String> docIdsAcc) {
        if (attachmentIds == null || attachmentIds.isEmpty()) {
            return;
        }
        for (String id : attachmentIds) {
            if (id == null || id.isBlank()) {
                continue;
            }
            Optional<AttachmentFile> located = sessionAttachments.locate(sessionId, id);
            if (located.isPresent()
                    && UploadRules.AttachmentKind.IMAGE.code().equals(located.get().meta().kind())) {
                imageAcc.add(MessageAttachment.fromStored(located.get().meta(), null));
            } else {
                docIdsAcc.add(id);
            }
        }
    }

    private List<LoadedDraftImage> loadDraftImages(long sessionId, List<String> draftImageIds) {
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
        List<LoadedDraftImage> loaded = new ArrayList<>(ids.size());
        for (String imageId : ids) {
            DraftStoredImage meta = draftImages.find(sessionId, imageId)
                    .orElseThrow(() -> new ClientException("图片已失效，请重新上传"));
            DraftImageContent content = draftImages.read(sessionId, imageId)
                    .orElseThrow(() -> new ClientException("图片已失效，请重新上传"));
            loaded.add(new LoadedDraftImage(imageId, meta.name(), content.mime(), content.data()));
        }
        return loaded;
    }

    private List<UploadedImageFile> readUploads(List<MultipartFile> files) {
        if (files == null || files.isEmpty()) {
            return List.of();
        }
        List<UploadedImageFile> uploads = new ArrayList<>();
        for (MultipartFile file : files) {
            if (file == null || file.isEmpty()) {
                continue;
            }
            String mime = UploadRules.requireImageMime(file.getContentType());
            byte[] bytes;
            try {
                bytes = file.getBytes();
            } catch (IOException failure) {
                throw new ClientException("读取上传图片失败");
            }
            UploadRules.ensureImageSize(bytes.length);
            uploads.add(new UploadedImageFile(file.getOriginalFilename(), mime, bytes));
        }
        UploadRules.ensureImageCount(uploads.size());
        return uploads;
    }

    /** 归档回滚：Schema 里新落盘的附件跟着落库失败一起删。 */
    private void deleteSchemaAttachments(long sessionId, SchemaImageArchiver.ArchivedSchemas archived) {
        if (archived == null || archived.storedAttachmentIds().isEmpty()) {
            return;
        }
        sessionAttachments.delete(sessionId, archived.storedAttachmentIds());
    }

    private void deleteImagesQuietly(long sessionId, List<MessageAttachment> images) {
        if (images == null || images.isEmpty()) {
            return;
        }
        List<String> ids = images.stream()
                .filter(MessageAttachment::isImage)
                .map(MessageAttachment::id)
                .toList();
        if (!ids.isEmpty()) {
            sessionAttachments.delete(sessionId, ids);
        }
    }

    private static List<MessageAttachment> mergeAttachments(List<MessageAttachment> images,
                                                            List<MessageAttachment> docs) {
        LinkedHashMap<String, MessageAttachment> byId = new LinkedHashMap<>();
        if (images != null) {
            images.forEach(item -> byId.putIfAbsent(item.id(), item));
        }
        if (docs != null) {
            docs.forEach(item -> byId.putIfAbsent(item.id(), item));
        }
        return List.copyOf(byId.values());
    }

    private static List<MessageAttachment> deduplicateById(List<MessageAttachment> list) {
        LinkedHashMap<String, MessageAttachment> byId = new LinkedHashMap<>();
        for (MessageAttachment item : list) {
            byId.putIfAbsent(item.id(), item);
        }
        return List.copyOf(byId.values());
    }

    private static Set<String> nonBlankSet(List<String> raw) {
        Set<String> set = new HashSet<>();
        for (String id : raw) {
            if (id != null && !id.isBlank()) {
                set.add(id);
            }
        }
        return set;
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

    private PendingTask head(long sessionId) {
        return pendingTasks.findBySession(sessionId).stream().findFirst().orElse(null);
    }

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
