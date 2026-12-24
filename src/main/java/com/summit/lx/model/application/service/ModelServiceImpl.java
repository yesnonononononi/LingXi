package com.summit.lx.model.application.service;

import com.summit.core.conf.TextModelConfig;
import com.summit.ddd.application.vo.PageResult;
import com.summit.ddd.application.vo.Result;
import com.summit.lx.model.infrastructure.config.ChatModelProperties;
import com.summit.lx.model.application.command.ModelConfigCommand;
import com.summit.lx.model.application.vo.ModelConfigVO;
import com.summit.lx.model.application.vo.ProviderModelGroupVO;
import com.summit.lx.model.application.vo.RuntimeModel;
import com.summit.lx.model.domain.ModelNoFoundException;
import com.summit.lx.model.domain.model.ModelConfig;
import com.summit.lx.model.domain.repo.ModelConfigRepository;
import com.summit.lx.provider.application.service.ProviderConfigService;
import com.summit.lx.provider.application.vo.ProviderConfigVO;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.model.PageSlice;
import com.summit.lx.user_configs.application.vo.SettingsView;
import com.summit.lx.user_configs.domain.model.BypassFeature;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 模型持久化密钥来源；提供方密钥仅在使用时读取，对外只返回掩码。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ModelServiceImpl implements ModelService {
    private final ModelConfigRepository modelConfigRepository;
    private final ProviderConfigService providerConfigService;
    private final ChatModelProperties chatModelProperties;

    @Override
    public Result<Void> add(ModelConfigCommand command) {
        throwIf(command == null, "模型配置不能为空");
        throwIf(command.vision() == null, "请明确选择模型是否支持图片输入");
        Long providerConfigId = requireProviderIfPresent(command.providerConfigId());
        boolean useProvider = command.useProvider() != null ? command.useProvider()
                : providerConfigId != null && providerConfigId > 0;
        if (useProvider) providerApiKey(providerConfigId);
        String apiKey = useProvider || command.apiKey() == null ? "" : command.apiKey().trim();
        ModelConfig modelConfig = new ModelConfig();
        modelConfig.changeModelName(command.modelName());
        modelConfig.changeApiKey(apiKey);
        modelConfig.changeVision(command.vision());
        modelConfig.changeCapability(command.capability());
        modelConfig.changeProtocol(command.protocol());
        modelConfig.changeProviderConfigId(providerConfigId);
        modelConfig.changeUseProvider(useProvider);
        modelConfig.changeHeaders(command.headers());
        applyBaseUrl(modelConfig, command.baseUrl());
        modelConfigRepository.save(modelConfig);
        return Result.success();
    }

    @Override
    public Result<Void> update(ModelConfigCommand command) {
        throwIf(command == null || command.id() == null, "修改模型必须提供模型标识");
        ModelConfig modelConfig = modelConfigRepository.findById(command.id()).orElseThrow(ClientException::new);
        boolean useProvider = command.useProvider() != null ? command.useProvider() : modelConfig.isUseProvider();
        Long providerConfigId = command.providerConfigId() != null
                ? requireProviderIfPresent(command.providerConfigId())
                : modelConfig.getProviderConfigId();
        String apiKey;
        if (useProvider) {
            providerApiKey(providerConfigId);
            apiKey = "";
        } else {
            // 编辑留空保留原值，清除仍走独立接口。
            apiKey = hasCredential(command) ? command.apiKey().trim() : modelConfig.getApiKey();
            // 客户端回传展示值时不能把掩码写成实际密钥。
            if (apiKey != null && apiKey.equals(modelConfig.getMaskedApiKey())) apiKey = modelConfig.getApiKey();
        }
        if (command.modelName() != null) modelConfig.changeModelName(command.modelName());
        if (command.capability() != null) modelConfig.changeCapability(command.capability());
        if (command.protocol() != null) modelConfig.changeProtocol(command.protocol());
        if (command.providerConfigId() != null) modelConfig.changeProviderConfigId(providerConfigId);
        // 端点写在用途与归属之后：跟随与否、推导哪种端点都取决于这两项。
        if (command.baseUrl() != null) applyBaseUrl(modelConfig, command.baseUrl());
        // 解除归属但没带端点：跟随态会变成「无从解析」，当场拒绝，不留给运行时静默失败。
        else if (isBlank(modelConfig.getBaseUrl())) applyBaseUrl(modelConfig, null);
        if (useProvider || command.apiKey() != null) modelConfig.changeApiKey(apiKey);
        if (command.vision() != null) modelConfig.changeVision(command.vision());
        if (command.useProvider() != null) modelConfig.changeUseProvider(command.useProvider());
        if (command.headers() != null) {
            modelConfig.changeHeaders(com.summit.lx.shared.model.ModelHeaderTemplates.resolveUpdate(
                    modelConfig.getHeaders(), command.headers(), true));
        }
        modelConfigRepository.updateById(modelConfig);
        return Result.success();
    }

    @Override
    public Result<Void> del(Long id) {
        ModelConfig modelConfig = modelConfigRepository.findById(id).orElseThrow(ModelNoFoundException::new);
        modelConfigRepository.delete(modelConfig);
        return Result.success();
    }

    @Override
    public Result<PageResult<ModelConfigVO>> list(Integer page, Integer pageSize) {
        int current = page == null || page < 1 ? 1 : page;
        int size = pageSize == null || pageSize < 1 ? 10 : pageSize;
        PageSlice<ModelConfig> pRes = modelConfigRepository.page(current, size);
        Map<Long, ProviderConfigVO> providers = providerIndex();
        PageResult<ModelConfigVO> result = new PageResult<>(
                pRes.current(),
                pRes.size(),
                pRes.total(),
                pRes.records().stream().map(model -> toVo(model, providers.get(model.getProviderConfigId()))).toList());
        return Result.success(result);
    }

    @Override
    public Result<ModelConfigVO> findById(Long id) {
        ModelConfig modelConfig = modelConfigRepository.findById(id).orElseThrow(ModelNoFoundException::new);
        return Result.success(toVo(modelConfig, providerIndex().get(modelConfig.getProviderConfigId())));
    }

    @Override
    public Result<List<ProviderModelGroupVO>> catalog() {
        List<ProviderConfigVO> providers = providerConfigService.findAllViews();
        Map<Long, List<ModelConfig>> grouped = new LinkedHashMap<>();
        List<ModelConfig> ungrouped = new ArrayList<>();
        Map<Long, ProviderConfigVO> providerById = new LinkedHashMap<>();
        for (ProviderConfigVO provider : providers) {
            if (provider.getId() != null) providerById.put(provider.getId(), provider);
        }
        for (ModelConfig model : modelConfigRepository.findAll()) {
            Long providerId = model.getProviderConfigId();
            if (providerId != null && providerById.containsKey(providerId)) {
                grouped.computeIfAbsent(providerId, key -> new ArrayList<>()).add(model);
            } else {
                // 悬空引用（预设已删除）也落这里，避免出现「没有归属组却挂着模型」的幽灵条目。
                ungrouped.add(model);
            }
        }

        List<ProviderModelGroupVO> groups = new ArrayList<>();
        for (ProviderConfigVO provider : providers) {
            List<ModelConfigVO> models = sortedModels(grouped.get(provider.getId()), provider);
            groups.add(ProviderModelGroupVO.builder()
                    .providerConfigId(provider.getId())
                    .providerName(provider.getName())
                    .providerIcon(provider.getIcon())
                    .baseUrl(provider.getBaseUrl())
                    .modelCount(models.size())
                    .models(models)
                    .build());
        }
        if (!ungrouped.isEmpty()) {
            List<ModelConfigVO> models = sortedModels(ungrouped, null);
            groups.add(ProviderModelGroupVO.builder()
                    .providerName(null)
                    .modelCount(models.size())
                    .models(models)
                    .build());
        }
        return Result.success(groups);
    }

    @Override
    public Result<Void> clearCredential(Long id) {
        // 模型必须存在：清除不存在模型的凭据要报错而不是静默成功（设计要求）。
        ModelConfig modelConfig = modelConfigRepository.findById(id).orElseThrow(ModelNoFoundException::new);
        modelConfig.changeApiKey("");
        modelConfig.changeUseProvider(false);
        modelConfigRepository.updateById(modelConfig);
        return Result.success();
    }

    @Override
    public TextModelConfig runtimeConfig(Long id, SettingsView settings) {
        RuntimeModel runtime = resolveRuntimeConfig(id, settings);
        runtime.requireChatModel();
        return runtime.textConfig();
    }

    @Override
    public TextModelConfig bypassRuntimeConfig(Long bypassModelId, SettingsView settings) {
        TextModelConfig config = runtimeConfig(bypassModelId, settings);
        // 旁路档位配了才压过 runtimeConfig 落下的全局档位，没配继续沿用全局；两处都空就不指定。
        String effort = settings == null ? null : settings.bypass().resolveReasoningEffort(settings.reasoningEffort());
        return effort == null ? config : config.toBuilder().reasoningEffort(effort).build();
    }

    @Override
    public RuntimeModel resolveRuntimeConfig(Long id, SettingsView settings) {
        throwIf(id == null, "未配置可用的模型连接");

        ModelConfig model = modelConfigRepository.findById(id).orElseThrow(ClientException::new);

        String apiKey = resolveApiKey(model);
        String baseUrl = resolveBaseUrl(model);
        throwIf(baseUrl == null || baseUrl.isBlank(), endpointMissingMessage(model, id));
        throwIf(apiKey == null || apiKey.isBlank() || model.getModelName() == null || model.getModelName().isBlank(),
                "模型连接配置不完整: " + id);
        // 跟随提供商 = 拿到的是 /v1 基础地址，由框架补本次操作的路径；覆盖 = 地址就是完整端点，逐字使用。
        boolean appendEndpoint = model.isFollowingProviderEndpoint();
        com.summit.lx.shared.model.ModelHeaderTemplates.Split splitHeaders = resolveHeaders(model);
        return RuntimeModel.create(
                new RuntimeModel.Connection(baseUrl, apiKey, model.getModelName(), model.getProtocol(),
                        model.getCapability(), model.isVision(), appendEndpoint,
                        splitHeaders.staticHeaders(), splitHeaders.dynamicTemplates()),
                settings, chatModelProperties.getTimeout(), resolveCompactModel(settings), chatModelProperties.promptCacheOptions());
    }

    /** 提供商默认头 + 模型覆盖头合并后，拆分为静态头（进冻结配置）与动态模板（按轮渲染）。 */
    private com.summit.lx.shared.model.ModelHeaderTemplates.Split resolveHeaders(ModelConfig model) {
        Map<String, String> providerHeaders = model.getProviderConfigId() == null
                ? Map.of()
                : providerConfigService.findHeaders(model.getProviderConfigId());
        Map<String, String> merged = com.summit.lx.shared.model.ModelHeaderTemplates.mergeHierarchy(
                providerHeaders, model.getHeaders());
        return com.summit.lx.shared.model.ModelHeaderTemplates.split(merged);
    }

    /** 未配置旁路模型、或压缩开关关闭时沿用对话模型；框架的 compactModel 只承担压缩用途。 */
    private RuntimeModel.CompactModel resolveCompactModel(SettingsView settings) {
        if (settings == null || !settings.bypass().active(BypassFeature.COMPACTION)) {
            return null;
        }
        Long bypassModelId = settings.bypass().modelId();
        ModelConfig compact = modelConfigRepository.findById(bypassModelId).orElse(null);
        if (compact == null) {
            log.warn("旁路模型不存在，已回落到对话模型: bypassModelId={}", bypassModelId);
            return null;
        }
        String apiKey = resolveApiKey(compact);
        String baseUrl = resolveBaseUrl(compact);
        if (isBlank(baseUrl) || isBlank(apiKey) || isBlank(compact.getModelName())) {
            log.warn("旁路模型连接配置不完整，已回落到对话模型: bypassModelId={}", bypassModelId);
            return null;
        }
        com.summit.lx.shared.model.ModelHeaderTemplates.Split compactHeaders = resolveHeaders(compact);
        return new RuntimeModel.CompactModel(baseUrl, apiKey, compact.getModelName(),
                compact.isFollowingProviderEndpoint(),
                compactHeaders.staticHeaders(), compactHeaders.dynamicTemplates(),
                // 摘要与其它旁路调用同一口径：旁路档位优先，没配沿用全局（两者都空则不指定）。
                settings.bypass().resolveReasoningEffort(settings.reasoningEffort()));
    }

    /**
     * 写入端点：留空即跟随提供商，此时必须能从提供商推导出端点，否则就是一条跑不起来的模型。
     *
     * <p>跟随不落副本：提供商改地址后这批模型自动跟上，正是它存在的理由。</p>
     */
    private void applyBaseUrl(ModelConfig model, String baseUrl) {
        if (baseUrl != null && !baseUrl.isBlank()) {
            model.changeBaseUrl(baseUrl);
            return;
        }
        throwIf(isBlank(providerEndpoint(model.getProviderConfigId())),
                model.getProviderConfigId() == null
                        ? "模型请求地址不能为空：未归属提供商时必须填写完整端点"
                        : "提供商未填写 API 基础地址，无法跟随其请求地址: " + model.getProviderConfigId());
        model.changeBaseUrl(null);
    }

    /** 运行时端点：模型存了完整端点就用它，否则用提供商的当前基础地址实时解析。 */
    private String resolveBaseUrl(ModelConfig model) {
        if (!isBlank(model.getBaseUrl())) return model.getBaseUrl();
        return providerEndpoint(model.getProviderConfigId());
    }

    private String providerEndpoint(Long providerConfigId) {
        if (providerConfigId == null || providerConfigId <= 0) return null;
        return providerConfigService.findView(providerConfigId).map(ProviderEndpoints::of).orElse(null);
    }

    /** 端点解析不出来的两种原因分开说：未知地址和未归属提供商，对策完全不同。 */
    private static String endpointMissingMessage(ModelConfig model, Long id) {
        if (model.getProviderConfigId() != null && model.getProviderConfigId() > 0) {
            return "模型端点跟随提供商，但提供商已删除或未填写 API 基础地址: " + model.getProviderConfigId();
        }
        return "模型请求地址未填写：请填写完整端点（含路径，如 https://api.deepseek.com/v1/chat/completions）: " + id;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /** 分组内按模型名排序：同一提供商的模型较多时，字母序比插入序更可预期。 */
    private List<ModelConfigVO> sortedModels(List<ModelConfig> models, ProviderConfigVO provider) {
        if (models == null || models.isEmpty()) return List.of();
        return models.stream()
                .sorted(Comparator.comparing(model -> model.getModelName() == null ? "" : model.getModelName()))
                .map(model -> toVo(model, provider))
                .toList();
    }

    private Map<Long, ProviderConfigVO> providerIndex() {
        return providerConfigService.findAllViews().stream()
                .filter(provider -> provider.getId() != null)
                .collect(Collectors.toMap(ProviderConfigVO::getId, Function.identity(), (first, second) -> first));
    }

    /** 新增/更新时显式指定的提供商必须存在；{@code 0} 表示解除归属，不做存在性校验。 */
    private Long requireProviderIfPresent(Long providerConfigId) {
        if (providerConfigId == null || providerConfigId <= 0) return providerConfigId;
        boolean exists = providerConfigService.findAllViews().stream()
                .anyMatch(provider -> providerConfigId.equals(provider.getId()));
        throwIf(!exists, "提供商配置不存在: " + providerConfigId);
        return providerConfigId;
    }

    private String resolveApiKey(ModelConfig model) {
        return model.isUseProvider() ? providerApiKey(model.getProviderConfigId()) : model.getApiKey();
    }

    /** 指定提供方后必须取得其当前密钥，不能使用模型残留的旧值。 */
    private String providerApiKey(Long providerConfigId) {
        throwIf(providerConfigId == null || providerConfigId <= 0, "使用提供方密钥时必须指定提供方");
        return providerConfigService.findApiKey(providerConfigId)
                .filter(key -> !key.isBlank())
                .orElseThrow(() -> new ClientException("提供方未配置 API Key: " + providerConfigId));
    }

    /** 列表允许展示失效配置，运行时再明确报错。 */
    private ModelConfigVO toVo(ModelConfig modelConfig, ProviderConfigVO provider) {
        boolean configured = modelConfig.isUseProvider()
                ? provider != null && provider.isCredentialConfigured()
                : !isBlank(modelConfig.getApiKey());
        // 跟随时展示解析结果：界面与列表看到的必须是这条模型真正会请求的地址。
        String effectiveBaseUrl = isBlank(modelConfig.getBaseUrl())
                ? ProviderEndpoints.of(provider)
                : modelConfig.getBaseUrl();
        return ModelConfigVO.builder()
                .id(modelConfig.getId())
                .modelName(modelConfig.getModelName())
                .baseUrl(effectiveBaseUrl)
                .followProviderEndpoint(modelConfig.isFollowingProviderEndpoint())
                .apiKey(modelConfig.isUseProvider() ? (provider == null ? null : provider.getApiKey()) : modelConfig.getMaskedApiKey())
                .provider(modelConfig.getProvider())
                .protocol(modelConfig.getProtocol())
                .capability(modelConfig.getCapability())
                .providerConfigId(modelConfig.getProviderConfigId())
                .providerName(provider == null ? null : provider.getName())
                .providerIcon(provider == null ? null : provider.getIcon())
                .vision(modelConfig.isVision())
                .useProvider(modelConfig.isUseProvider())
                .credentialConfigured(configured)
                .headers(com.summit.lx.shared.model.ModelHeaderTemplates.maskForView(modelConfig.getHeaders()))
                .build();
    }

    /** 请求带了可用的 API Key（三态判断：带 = 替换，不带 = 保留）。 */
    private static boolean hasCredential(ModelConfigCommand command) {
        return command.apiKey() != null && !command.apiKey().isBlank();
    }

    private void throwIf(boolean condition, String err) {
        if (condition) throw new ClientException(err);
    }
}
