package com.summit.dp.acp.application;

import com.summit.ddd.application.vo.PageResult;
import com.summit.ddd.application.vo.Result;
import com.summit.dp.acp.contract.AcpRequests;
import com.summit.dp.acp.contract.ConfigOption;
import com.summit.dp.acp.contract.SessionSnapshot;
import com.summit.dp.model.application.service.ModelService;
import com.summit.dp.model.application.vo.ModelConfigVO;
import com.summit.dp.session.application.service.SessionService;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.vo.SessionVO;
import com.summit.dp.turn.domain.model.SubmitMode;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 负责 ACP {@link SessionSnapshot} 组装与会话级配置变更（mode / modelId / permissionMode）。
 */
@Service
@RequiredArgsConstructor
public class AcpConfigService {

    private static final List<String> AVAILABLE_MODES = List.of("AUTO", "PLAN", "ASK");

    private final SessionRepository sessionRepository;
    private final SessionService sessionService;
    private final ModelService modelService;

    /** 按请求补丁更新会话级配置，并返回权威快照。 */
    public SessionSnapshot applyPatch(long sessionId, AcpRequests.ConfigPatchRequest request) {
        Session session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new ClientException("会话不存在: " + sessionId));
        if (request != null) {
            if (request.mode() != null && !request.mode().isBlank()) {
                session.changeSubmitMode(SubmitMode.parseStrict(request.mode()));
            }
            if (request.permissionMode() != null) {
                String trimmed = request.permissionMode().trim();
                session.changePermissionMode(trimmed.isEmpty() ? null : parseSelectablePermissionMode(trimmed));
            }
            if (request.modelId() != null) {
                String trimmed = request.modelId().trim();
                session.changeModelId(trimmed.isEmpty() ? null : validateModelId(trimmed));
            }
            sessionRepository.update(List.of(session));
        }
        SessionVO authoritative = sessionService.findById(sessionId).getData();
        if (authoritative == null) {
            throw new ClientException("会话不存在: " + sessionId);
        }
        return toSnapshot(authoritative);
    }

    /** 将视图对象转换为统一会话快照。 */
    public SessionSnapshot toSnapshot(SessionVO vo) {
        String currentMode = vo.getSubmitMode() == null ? "AUTO" : vo.getSubmitMode();
        String modelId = vo.getModelId() == null ? null : Long.toString(vo.getModelId());
        String status = vo.getRunStatus() == null ? "IDLE" : vo.getRunStatus();
        return new SessionSnapshot(
                Long.toString(vo.getId()),
                vo.getCwd(),
                vo.getName(),
                status,
                currentMode,
                AVAILABLE_MODES,
                vo.getPermissionMode(),
                modelId,
                buildConfigOptions(vo.getPermissionMode(), modelId),
                vo.getCreateTime(),
                vo.getUpdateTime()
        );
    }

    private List<ConfigOption> buildConfigOptions(String currentPermissionMode, String currentModelId) {
        List<ConfigOption> result = new ArrayList<>();
        List<ConfigOption.OptionValue> permissionValues = AgentPermissionMode.selectableModes().stream()
                .map(mode -> new ConfigOption.OptionValue(mode.name(), mode.name(), null))
                .toList();
        result.add(new ConfigOption("permissionMode", "Permission Mode", "permission",
                currentPermissionMode, permissionValues));

        List<ConfigOption.OptionValue> modelValues = new ArrayList<>();
        PageResult<ModelConfigVO> page = modelService.list(1, 200).getData();
        if (page != null && page.getRecords() != null) {
            for (ModelConfigVO model : page.getRecords()) {
                modelValues.add(new ConfigOption.OptionValue(
                        Long.toString(model.getId()), model.getModelName(), model.getProviderName()));
            }
        }
        result.add(new ConfigOption("modelId", "Model", "model", currentModelId, modelValues));
        return result;
    }

    private static AgentPermissionMode parseSelectablePermissionMode(String raw) {
        try {
            return AgentPermissionMode.parseSelectableStrict(raw);
        } catch (IllegalArgumentException e) {
            throw new ClientException(e.getMessage());
        }
    }

    private Long validateModelId(String raw) {
        Long id = parseId(raw, "modelId");
        Result<ModelConfigVO> found = modelService.findById(id);
        if (found == null || found.getData() == null) {
            throw new ClientException("模型不存在: " + id);
        }
        return id;
    }

    private static Long parseId(String raw, String field) {
        try {
            return Long.valueOf(raw);
        } catch (NumberFormatException e) {
            throw new ClientException(field + " 格式不正确: " + raw);
        }
    }
}
