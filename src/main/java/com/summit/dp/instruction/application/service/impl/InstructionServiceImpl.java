package com.summit.dp.instruction.application.service.impl;

import com.summit.core.conf.ModelConfig;
import com.summit.core.conversation.api.ChatResponseEntity;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.ddd.application.vo.Result;
import com.summit.dp.instruction.api.vo.InstructionVO;
import com.summit.dp.instruction.application.service.InstructionService;
import com.summit.dp.instruction.application.support.InstructionTextReader;
import com.summit.dp.instruction.application.support.PredictionContextAssembler;
import com.summit.dp.instruction.domain.model.Instruction;
import com.summit.dp.instruction.domain.repository.InstructionRepository;
import com.summit.dp.model.application.service.ModelChatGateway;
import com.summit.dp.model.application.service.ModelService;
import com.summit.dp.session.application.port.PendingInputProbe;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.model.SessionMessage;
import com.summit.dp.session.domain.repo.MessageRepository;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.turn.domain.model.ChatTurn;
import com.summit.dp.turn.domain.model.ChatTurnStatus;
import com.summit.dp.turn.domain.repo.ChatTurnRepository;
import com.summit.dp.user_configs.application.service.SettingsProvider;
import com.summit.dp.user_configs.application.service.UserConfigService;
import com.summit.dp.user_configs.application.vo.SettingsView;
import com.summit.dp.user_configs.application.vo.UserConfigVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * 指令预测：拿已终态轮次的「用户提问 + Agent 终态正文」让模型猜用户下一句会说什么。
 *
 * <p>对外只有两个入口：{@code next} 取（或生成）该轮的预测，{@code accept} 记一次采纳。
 * 同一轮只有一个请求能拿到生成权，锁内要复检「库里已生成」和「会话是否已经开跑新一轮」；
 * 跨进程与重启由 {@code (session_id, turn_id)} 唯一索引兜底。</p>
 * <p>喂给模型的内容由 {@link PredictionContextAssembler} 统一装配（本轮问答 + 最近几轮历史 + 涉及文件），
 * 本类只负责取数、闸门与落库。</p>
 * <p>不生成的情况（功能未开启、轮次未正常完成、队列里还有接力消息、子会话）统一返回空，不当成错误。</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class InstructionServiceImpl implements InstructionService {

    /** 预测只输出一句话，输出预算与压缩模型的 32768 区分开。 */
    private static final int PREDICT_MAX_TOKENS = 512;
    private static final Duration PREDICT_TIMEOUT = Duration.ofSeconds(30);

    private final InstructionRepository instructionRepository;
    private final SessionRepository sessionRepository;
    private final MessageRepository messageRepository;
    private final ChatTurnRepository chatTurnRepository;
    private final PendingInputProbe pendingChats;
    private final UserConfigService userConfigService;
    private final ModelService modelService;
    private final SettingsProvider settingsProvider;
    private final ModelChatGateway chatGateway;
    private final InstructionTextReader textReader;
    /** 正在生成预测的轮次（{@code sessionId:turnId}）：占位成功才算拿到这一轮的生成权，释放必须无条件。 */
    private final Set<String> generating = ConcurrentHashMap.newKeySet();

    @Override
    public Result<InstructionVO> next(Long sessionId, Long turnId) {
        throwIf(sessionId == null || turnId == null, "会话或轮次标识不能为空");
        // 子会话是委派出来的执行体，用户不会在里面继续输入；必须在查旧预测之前拒绝，
        // 否则子会话里历史遗留的预测行照样会被返回。
        Session session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new ClientException("会话不存在: " + sessionId));
        throwIf(session.isSubSession(), "子会话不支持指令预测");
        // 不论新旧，这一轮只返回一条：已有预测直接复用，不再花模型调用。
        Optional<Instruction> existing = instructionRepository.findBySessionAndTurn(sessionId, turnId);
        if (existing.isPresent()) {
            return Result.success(toVO(existing.get()));
        }

        UserConfigVO userConfig = userConfigService.current().getData();
        Long predicateModelId = userConfig == null ? null : userConfig.getPredicateModelId();
        // 功能没开（或模型没选）：前端只是问一句，返回空即可。
        if (predicateModelId == null) {
            return Result.success(null);
        }

        // 队列里还有待发送消息：这一轮会被接力，用户的「下一句」已经存在，预测没有意义。
        if (pendingChats.hasPending(sessionId)) {
            return Result.success(null);
        }

        ChatTurn turn = chatTurnRepository.findById(turnId)
                .orElseThrow(() -> new ClientException("轮次不存在: " + turnId));
        throwIf(!sessionId.equals(turn.getSessionId()), "轮次不属于该会话");
        // 只对「正常完成」的轮次预测：状态只认 chat_turn.status，前端的终态判断只是触发时机。
        // 失败/取消的轮次没有可信的下文 —— 拿错误现场去猜用户下一句，只会把跑歪的对话当成走向。
        if (turn.getStatus() != ChatTurnStatus.COMPLETED) {
            return Result.success(null);
        }

        List<SessionMessage> messages = messageRepository.findByTurnIds(sessionId, List.of(turnId));
        String userText = textReader.lastUserText(messages);
        String agentText = textReader.finalAgentText(messages);
        if (userText == null || agentText == null) {
            log.warn("指令预测跳过: reason=缺少用户消息或 Agent 终态正文, sessionId={}, turnId={}", sessionId, turnId);
            return Result.success(null);
        }

        PredictionContextAssembler.PredictionContext context = PredictionContextAssembler.assemble(
                new PredictionContextAssembler.PredictionContextInput(userText, agentText,
                        priorTurns(sessionId, turnId)));
        log.info("指令预测装配: sessionId={}, turnId={}, version={}, segments={}", sessionId, turnId,
                PredictionContextAssembler.CURRENT_PROMPT_VERSION, context.segments());

        Optional<Instruction> generated = generateOnce(sessionId, turnId, predicateModelId, context);
        return Result.success(generated.map(this::toVO).orElse(null));
    }

    @Override
    public Result<Void> accept(Long sessionId, Long turnId) {
        throwIf(sessionId == null || turnId == null, "会话或轮次标识不能为空");
        // 采纳上报是弱信号：命中 0 行（已采纳过 / 该轮没有预测行 / 轮次已过期）都不报错，
        // 用户已经切到输入框，这里抛错只会弹一个他完全看不懂的提示。
        instructionRepository.markAccepted(sessionId, turnId);
        return Result.success(null);
    }

    /**
     * 同一轮只许一个请求去调模型：在 {@code generating} 里占位成功才算拿到锁，其余请求当场返回空。
     *
     * <p>为什么后到者不等：先到者马上会把结果落库，下一次触发（前端静止 5 秒后）直接命中旧结果；
     * 让第二个请求陪着模型再挂 30 秒只会白占一个 HTTP 线程。</p>
     *
     * <p>锁内要重判两次：库里的旧结果（别的线程或别的进程刚写完）与会话是否已经开跑新一轮 ——
     * 后者尤其容易被忽略，取锁到调模型之间用户完全可能已经发出了下一条。</p>
     */
    private Optional<Instruction> generateOnce(Long sessionId, Long turnId, Long modelId,
                                               PredictionContextAssembler.PredictionContext context) {
        String key = sessionId + ":" + turnId;
        if (!generating.add(key)) {
            log.info("指令预测跳过: reason=该轮已在生成, sessionId={}, turnId={}", sessionId, turnId);
            return Optional.empty();
        }
        try {
            Optional<Instruction> stored = instructionRepository.findBySessionAndTurn(sessionId, turnId);
            if (stored.isPresent()) {
                return stored;
            }
            if (hasNewerTurn(sessionId, turnId)) {
                log.info("指令预测跳过: reason=会话已经开始新一轮, sessionId={}, turnId={}", sessionId, turnId);
                return Optional.empty();
            }
            return Optional.of(saveOnce(sessionId, turnId, modelId, context));
        } finally {
            // 必须无条件释放：留着就是随轮次增长的内存泄漏，也会让这一轮再也生成不出来。
            generating.remove(key);
        }
    }

    /**
     * 取最近几轮的历史问答（新 → 旧），只保留正常完成的轮次。
     *
     * <p>失败的轮次不进历史：它的正文是错误现场，拿它当语境会把模型引到跑歪的那条线上。
     * 一次 IN 查询取回全部历史消息，不按轮逐次查。</p>
     */
    private List<PredictionContextAssembler.PriorTurn> priorTurns(Long sessionId, Long turnId) {
        List<ChatTurn> turns = chatTurnRepository.findLatest(sessionId, turnId,
                PredictionContextAssembler.historyTurns());
        List<Long> completedIds = turns.stream()
                .filter(turn -> turn.getStatus() == ChatTurnStatus.COMPLETED && turn.getId() != null)
                .map(ChatTurn::getId)
                .toList();
        if (completedIds.isEmpty()) {
            return List.of();
        }
        Map<Long, List<SessionMessage>> messagesByTurn = messageRepository.findByTurnIds(sessionId, completedIds)
                .stream()
                .filter(message -> message.getTurnId() != null)
                .collect(Collectors.groupingBy(SessionMessage::getTurnId));

        List<PredictionContextAssembler.PriorTurn> history = new ArrayList<>(completedIds.size());
        for (Long completedId : completedIds) {
            List<SessionMessage> historyMessages = messagesByTurn.getOrDefault(completedId, List.of());
            String historyUser = textReader.lastUserText(historyMessages);
            String historyAgent = textReader.finalAgentText(historyMessages);
            if (historyUser != null && historyAgent != null) {
                history.add(new PredictionContextAssembler.PriorTurn(historyUser, historyAgent));
            }
        }
        return history;
    }

    /**
     * 窗口期内是否已经开跑了新一轮：待发送队列进了人，或者库里已经落了更新的一轮。
     *
     * <p>用户手速完全可能快过模型延迟，此时上一轮的「下一句」早已被真实输入取代。</p>
     */
    private boolean hasNewerTurn(Long sessionId, Long turnId) {
        if (pendingChats.hasPending(sessionId)) {
            return true;
        }
        return chatTurnRepository.findFromId(sessionId, turnId).stream()
                .anyMatch(turn -> turn.getId() != null && turn.getId() > turnId);
    }

    private Instruction saveOnce(Long sessionId, Long turnId, Long modelId,
                                 PredictionContextAssembler.PredictionContext context) {
        String prediction = predict(modelId, context);
        Instruction instruction = Instruction.builder()
                .sessionId(sessionId)
                .turnId(turnId)
                .modelId(modelId)
                .nextInstruction(prediction)
                .promptVersion(PredictionContextAssembler.CURRENT_PROMPT_VERSION)
                .createAt(Instant.now())
                .updateAt(Instant.now())
                .build();
        try {
            instructionRepository.save(instruction);
        } catch (DuplicateKeyException collision) {
            // 别的进程抢先落库：复用先到者那一行，别让用户看到系统错误。
            return instructionRepository.findBySessionAndTurn(sessionId, turnId).orElse(instruction);
        }
        return instruction;
    }

    private String predict(Long modelId, PredictionContextAssembler.PredictionContext context) {
        SettingsView settings = settingsProvider.current().orElse(null);
        // 预测不是对话：不回传思考、只给一句话的预算，超时也按短请求收敛。
        ModelConfig config = modelService.runtimeConfig(modelId, settings).toBuilder()
                .returnThinking(false)
                .sendThinking(false)
                .maxTokens(PREDICT_MAX_TOKENS)
                .timeout(PREDICT_TIMEOUT)
                .build();
        ChatResponseEntity response;
        try {
            response = chatGateway.chat(config, context.systemPrompt(), context.content());
        } catch (Exception error) {
            log.warn("指令预测失败: modelId={}", modelId, error);
            throw new ClientException("指令预测失败，请检查预测模型连接后重试");
        }
        AiMessageEntity message = response == null ? null : response.getAiMessageEntity();
        throwIf(message == null || message.getToolCalls() != null && !message.getToolCalls().isEmpty(),
                "预测模型返回了工具调用，未生成可用指令，请重试");
        throwIf(response.getMeta() != null && response.getMeta().getFinishReason() == ChatResponseEntity.FinishReason.LENGTH,
                "预测结果超过模型输出限制，请调大预测模型的输出上限后重试");
        throwIf(message.text() == null || message.text().isBlank(), "预测模型未返回可用的指令，请重试");
        return message.text().strip();
    }

    private InstructionVO toVO(Instruction instruction) {
        return InstructionVO.builder()
                .sessionId(instruction.getSessionId())
                .turnId(instruction.getTurnId())
                .nextInstruction(instruction.getNextInstruction())
                .build();
    }

    /** 参数非法直接拒绝；其余「不该预测」的情形返回空数据。 */
    private static void throwIf(boolean condition, String message) {
        if (condition) {
            throw new ClientException(message);
        }
    }
}
