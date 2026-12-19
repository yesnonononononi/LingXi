package com.summit.dp.workflow.application.session;

import com.summit.ddd.application.vo.PageResult;
import com.summit.dp.model.application.service.ModelService;
import com.summit.dp.model.application.vo.ModelConfigVO;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.vo.SessionVO;
import com.summit.dp.turn.domain.model.SubmitMode;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.workflow.application.session.contract.ConfigOption;
import com.summit.dp.workflow.application.session.contract.SessionApiRequests;
import com.summit.dp.workflow.application.session.contract.SessionSnapshot;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 负责统一 {@link SessionSnapshot} 组装与会话级配置变更（mode / modelId / permissionMode）。
 */
@Service
@RequiredArgsConstructor
public class SessionConfigService {

    private static final List<String> AVAILABLE_MODES = List.of("AUTO", "PLAN", "ASK");

    private final SessionRepository sessionRepository;
    private final ModelService modelService;

    /** 按请求补丁更新会话级配置，并返回最新快照。 */
    public SessionSnapshot applyPatch(long sessionId, SessionApiRequests.ConfigPatchRequest request) {
        Session session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new ClientException("会话不存在: " + sessionId));
        if (request != null) {
            if (request.mode() != null && !request.mode().isBlank()) {
                session.changeSubmitMode(SubmitMode.parseStrict(request.mode()));
            }
            if (request.permissionMode() != null) {
                String trimmed = request.permissionMode().trim();
                session.changePermissionMode(trimmed.isEmpty() ? null : parsePermissionMode(trimmed));
            }
            if (request.modelId() != null) {
                String trimmed = request.modelId().trim();
                session.changeModelId(trimmed.isEmpty() ? null : parseId(trimmed, "modelId"));
            }
            sessionRepository.update(List.of(session));
        }
        return toSnapshot(session);
    }

    /** 将领域模型转换为统一会话快照。 */
    public SessionSnapshot toSnapshot(Session session) {
        String currentMode = session.getSubmitMode() == null ? "AUTO" : session.getSubmitMode().name();
        String modelId = session.getModelId() == null ? null : Long.toString(session.getModelId());
        String permissionMode = session.getPermissionMode() == null ? null : session.getPermissionMode().name();
        return new SessionSnapshot(
                Long.toString(session.getId()),
                session.getCwd(),
                session.getName(),
                "IDLE",
                currentMode,
                AVAILABLE_MODES,
                permissionMode,
                modelId,
                buildConfigOptions(permissionMode, modelId),
                session.getCreateTime(),
                session.getUpdateTime()
        );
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
        List<ConfigOption.OptionValue> permissionValues = Arrays.stream(AgentPermissionMode.values())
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

    private static AgentPermissionMode parsePermissionMode(String raw) {
        try {
            return AgentPermissionMode.valueOf(raw.toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new ClientException("不支持的权限档位: " + raw);
        }
    }

    private static Long parseId(String raw, String field) {
        try {
            return Long.valueOf(raw);
        } catch (NumberFormatException e) {
            throw new ClientException(field + " 格式不正确: " + raw);
        }
    }
}
