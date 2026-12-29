package com.summit.lx.model.application.service;

import com.summit.lx.model.application.command.BatchModelCommand;
import com.summit.lx.model.application.vo.BatchModelResult;
import com.summit.lx.model.domain.model.ModelCapability;
import com.summit.lx.model.domain.model.ModelConfig;
import com.summit.lx.model.domain.repo.ModelConfigRepository;
import com.summit.lx.provider.application.service.ProviderConfigService;
import com.summit.lx.provider.application.vo.ProviderConfigVO;
import com.summit.lx.shared.exception.ClientException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 批次复用提供商连接；重复名称跳过，任一写入失败则整批回滚。 */
@Service
@RequiredArgsConstructor
public class BatchModelService {
    public static final int MAX_BATCH_SIZE = 200;
    private final ModelConfigRepository repository;
    private final ProviderConfigService providerService;

    @Transactional(rollbackFor = Exception.class)
    public BatchModelResult add(BatchModelCommand command) {
        throwIf(command == null || command.providerConfigId() == null, "批量添加必须选择提供商");
        throwIf(command.modelNames() == null || command.modelNames().isEmpty(), "请至少填写一个模型名称");
        throwIf(command.modelNames().size() > MAX_BATCH_SIZE, "单次最多添加 " + MAX_BATCH_SIZE + " 个模型");
        throwIf(command.vision() == null, "请明确选择模型是否支持图片输入");
        ProviderConfigVO provider = providerService.findAllViews().stream()
                .filter(item -> command.providerConfigId().equals(item.getId())).findFirst().orElseThrow(ClientException::new);
        throwIf(provider.getBaseUrl() == null || provider.getBaseUrl().isBlank(), "请先为提供商填写 API 基础地址");
        String key = providerService.findApiKey(provider.getId()).orElseThrow(ClientException::new);
        throwIf(key.isBlank(), "请先为提供商配置 API Key");
        ModelCapability capability = command.capability() == null ? ModelCapability.CHAT : command.capability();

        List<ModelConfig> candidates = new ArrayList<>();
        Set<String> requestedNames = new LinkedHashSet<>();
        for (String name : command.modelNames()) {
            throwIf(name == null || name.isBlank(), "模型名称不能为空");
            throwIf(name.trim().length() > ModelConfig.MODEL_NAME_MAX_LENGTH, "模型名称不能超过 " + ModelConfig.MODEL_NAME_MAX_LENGTH + " 个字符");
            if (!requestedNames.add(name.trim())) continue;
            ModelConfig model = new ModelConfig();
            model.changeModelName(name);
            // 端点不落副本：这条模型跟随提供商，运行时按提供商当前配置解析。
            model.changeUseProvider(true);
            model.changeProviderConfigId(provider.getId());
            model.changeVision(command.vision());
            model.changeCapability(capability);
            candidates.add(model);
        }

        // 判重与插入由仓储在同一文件锁内一次完成：先读后写会让并发批次各自通过判重后插入同名模型。
        // 判重按「模型名 + 用途」：同名模型的朗读行和对话共存是常态。
        List<String> skipped = repository.saveMissing(candidates);
        return new BatchModelResult(candidates.size() - skipped.size(), skipped);
    }

    private void throwIf(boolean condition, String err) {
        if (condition) throw new ClientException(err);
    }
}
