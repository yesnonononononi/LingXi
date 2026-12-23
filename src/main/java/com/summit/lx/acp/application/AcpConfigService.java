package com.summit.lx.acp.application;

import com.summit.ddd.application.vo.PageResult;
import com.summit.ddd.application.vo.Result;
import com.summit.lx.acp.contract.AcpRequests;
import com.summit.lx.acp.contract.ConfigOption;
import com.summit.lx.acp.contract.SessionSnapshot;
import com.summit.lx.agent.application.command.AgentCommand;
import com.summit.lx.agent.application.service.AgentService;
import com.summit.lx.model.application.service.ModelService;
import com.summit.lx.model.application.vo.ModelConfigVO;
import com.summit.lx.session.application.service.SessionService;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.vo.SessionVO;
import com.summit.lx.shared.model.AgentPermissionMode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 负责 ACP {@link SessionSnapshot} 组装与会话级配置变更（modelId / permissionMode）。
 *
 * <p>{@code modelId} 是会话行上的属性；{@code permissionMode} 是 Agent 粒度的属性，外部链路设置的
 * 这一项暂时定为默认智能体档位的读写（默认智能体的档位就是全局权限）。单轮的 {@code /plan}
 * 开关属于 {@code session/prompt} 请求本身，不进会话快照 —— 它不落库、也不成为会话状态。</p>
 */
@Service
@RequiredArgsConstructor
public class AcpConfigService {

    private final SessionRepository sessionRepository;
    private final SessionService sessionService;
    private final ModelService modelService;
    private final AgentService agentService;

    /** 按请求补丁更新会话级配置，并返回权威快照。 */
    public SessionSnapshot applyPatch(long sessionId, AcpRequests.ConfigPatchRequest request) {
        Session session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new ClientException("会话不存在: " + sessionId));
        if (request != null && request.modelId() != null) {
            String trimmed = request.modelId().trim();
            session.changeModelId(trimmed.isEmpty() ? null : validateModelId(trimmed));
            sessionRepository.update(List.of(session));
        }
        // 档位不落在会话上：写的是默认智能体的档位（见类注释）。
        if (request != null && request.permissionMode() != null) {
            applyPermissionMode(request.permissionMode());
        }
        SessionVO authoritative = sessionService.findById(sessionId).getData();
        if (authoritative == null) {
            throw new ClientException("会话不存在: " + sessionId);
        }
        return toSnapshot(authoritative);
    }

    /** 将视图对象转换为统一会话快照；档位取默认智能体当前档位。 */
    public SessionSnapshot toSnapshot(SessionVO vo) {
        String modelId = vo.getModelId() == null ? null : Long.toString(vo.getModelId());
        String status = vo.getRunStatus() == null ? "IDLE" : vo.getRunStatus();
        String permissionMode = agentService.defaultAgent().getPermissionMode();
        return new SessionSnapshot(
                Long.toString(vo.getId()),
                vo.getCwd(),
                vo.getName(),
                status,
                permissionMode,
                modelId,
                buildConfigOptions(permissionMode, modelId),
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

    /** 写入默认智能体的权限档位；非法档位由 Agent 的校验拒掉。 */
    private void applyPermissionMode(String raw) {
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            throw new ClientException("权限档位不能为空");
        }
        AgentCommand command = new AgentCommand();
        command.setId(agentService.defaultAgent().getId());
        command.setPermissionMode(trimmed);
        agentService.update(command);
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
