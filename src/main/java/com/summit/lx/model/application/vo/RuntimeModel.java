package com.summit.lx.model.application.vo;

import com.summit.core.conf.AudioModelConfig;
import com.summit.core.conf.CompactModelConfig;
import com.summit.core.conf.ModelConfig;
import com.summit.core.conf.TextModelConfig;
import com.summit.core.conf.VisionModelConfig;
import com.summit.core.model.ModelProtocol;
import com.summit.lx.model.domain.model.ModelCapability;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.model.ModelHeaderTemplates;
import com.summit.lx.user_configs.application.vo.SettingsView;

import java.time.Duration;
import java.util.Map;

/** 连接参数与能力声明必须来自同一次配置读取，避免混用修改前后的模型。 */
public record RuntimeModel(ModelConfig config, boolean vision, ModelCapability capability, HeaderTemplates headerTemplates) {

    /** 生图/图片编辑一次请求的超时：画一张图起步几十秒，对话的默认预算会把它当超时。 */
    private static final Duration IMAGE_TIMEOUT = Duration.ofMinutes(5);

    public RuntimeModel {
        headerTemplates = headerTemplates == null ? HeaderTemplates.EMPTY : headerTemplates;
    }

    /** 文本模型的常用形态：对话、工具调用与旁路压缩都落到这一支。 */
    public RuntimeModel(ModelConfig config, boolean vision) {
        this(config, vision, ModelCapability.CHAT, HeaderTemplates.EMPTY);
    }

    /** 兼容既有三参构造：无动态请求头模板。 */
    public RuntimeModel(ModelConfig config, boolean vision, ModelCapability capability) {
        this(config, vision, capability, HeaderTemplates.EMPTY);
    }

    /**
     * 主模型与独立旁路压缩模型的动态请求头模板集合（不参与 {@code ModelConfig} 冻结）。
     *
     * <p>主连接与独立旁路连接可能分属不同提供商，各自保留模板以在每次执行时对称渲染进
     * {@code AgentRequest.requestHeaders} 与 {@code AgentRequest.compactRequestHeaders}。</p>
     */
    public record HeaderTemplates(Map<String, String> primary, Map<String, String> compact) {
        public static final HeaderTemplates EMPTY = new HeaderTemplates(Map.of(), Map.of());

        public HeaderTemplates {
            primary = primary == null ? Map.of() : Map.copyOf(primary);
            compact = compact == null ? Map.of() : Map.copyOf(compact);
        }

        public Map<String, String> renderPrimary(ModelHeaderTemplates.HeaderContext context) {
            return ModelHeaderTemplates.render(primary, context);
        }

        public Map<String, String> renderCompact(ModelHeaderTemplates.HeaderContext context) {
            return ModelHeaderTemplates.render(compact, context);
        }
    }

    /** 按单次运行上下文渲染主模型动态请求头。 */
    public Map<String, String> renderRequestHeaders(ModelHeaderTemplates.HeaderContext context) {
        return headerTemplates.renderPrimary(context);
    }

    /** 按单次运行上下文渲染独立旁路压缩模型动态请求头。 */
    public Map<String, String> renderCompactRequestHeaders(ModelHeaderTemplates.HeaderContext context) {
        return headerTemplates.renderCompact(context);
    }

    /**
     * 这一行真正说话的配置族。
     *
     * <p>框架按能力拆了配置类型，取错族会当场报「这里要文本配置」，而不是让一个字段没人读。</p>
     */
    public TextModelConfig textConfig() {
        return config.asText();
    }

    /** 生图与图片编辑的配置族。 */
    public VisionModelConfig imageConfig() {
        return config.asVision();
    }

    /** 朗读与语音输入的配置族。 */
    public AudioModelConfig audioConfig() {
        return config.asAudio();
    }

    /**
     * 以调用方声明的档位覆写本次执行的思考强度。
     *
     * <p>档位只有两级来源：Agent 上声明的档位（更具体）与全局设置（兜底）。模型行不再自带档位，
     * 否则用户会在两处为同一个问题做决定，而其中一处永远赢。</p>
     *
     * @param reasoningEffort Agent 声明的档位；{@code null} 表示沿用全局设置
     */
    public void overrideReasoningEffort(String reasoningEffort) {
        if (reasoningEffort != null) textConfig().setReasoningEffort(reasoningEffort);
    }

    /**
     * 对话循环只服务文本模型。
     *
     * <p>生图与语音各自有专用通道：把非文本行装配进对话请求，整轮回复会变成一张图或一段音频。
     * 判据是这一行声明的用途，与线路协议无关 —— 协议只说怎么发请求，不说发什么。</p>
     */
    public void requireChatModel() {
        if (capability != ModelCapability.CHAT) {
            throw new ClientException("此处只能使用文本模型；生图与语音模型请在其它模型配置中选择");
        }
    }

    /**
     * 专用压缩模型的连接参数快照；{@code null} 表示沿用对话模型做摘要。
     *
     * <p>与 {@link CompactModelConfig} 同形，但只在应用层内部流转，不把框架类型泄漏给调用方。
     * 端点形态与请求头均跟着这条旁路模型自己的声明走。</p>
     */
    public record CompactModel(String baseUrl, String apiKey, String modelName, boolean appendEndpoint,
                               Map<String, String> staticHeaders, Map<String, String> dynamicHeaderTemplates) {
        public CompactModel {
            staticHeaders = staticHeaders == null ? Map.of() : Map.copyOf(staticHeaders);
            dynamicHeaderTemplates = dynamicHeaderTemplates == null ? Map.of() : Map.copyOf(dynamicHeaderTemplates);
        }

        public CompactModel(String baseUrl, String apiKey, String modelName, boolean appendEndpoint) {
            this(baseUrl, apiKey, modelName, appendEndpoint, Map.of(), Map.of());
        }
    }

    /**
     * 一次配置读取解析出的连接事实。
     *
     * @param appendEndpoint 是否为「跟随提供商」的基础地址：是则由框架补操作路径，否则地址就是完整端点
     */
    public record Connection(String baseUrl, String apiKey, String modelName, ModelProtocol protocol,
                             ModelCapability capability, boolean vision, boolean appendEndpoint,
                             Map<String, String> staticHeaders, Map<String, String> dynamicHeaderTemplates) {
        public Connection {
            staticHeaders = staticHeaders == null ? Map.of() : Map.copyOf(staticHeaders);
            dynamicHeaderTemplates = dynamicHeaderTemplates == null ? Map.of() : Map.copyOf(dynamicHeaderTemplates);
        }

        public Connection(String baseUrl, String apiKey, String modelName, ModelProtocol protocol,
                          ModelCapability capability, boolean vision, boolean appendEndpoint) {
            this(baseUrl, apiKey, modelName, protocol, capability, vision, appendEndpoint, Map.of(), Map.of());
        }
    }

    /**
     * 按用途装配配置：连接事实三支共用，各自的请求语义只写在自己那一支。
     *
     * @param settings    当前设置；{@code null} 表示没有任何用户设置，取默认值
     * @param timeout     这一族请求的超时；生图按自己的量级另取
     * @param compactModel 专用压缩模型；{@code null} 表示沿用对话模型
     * @param promptCache 前缀缓存开关；{@code null} 表示不下发 anthropicOptions
     */
    public static RuntimeModel create(Connection connection, SettingsView settings, Duration timeout,
                                      CompactModel compactModel, PromptCacheOptions promptCache) {
        ModelCapability capability = connection.capability() == null ? ModelCapability.CHAT : connection.capability();
        // 生图一次调用要画几十秒到几分钟，对话的超时预算对它不够用；两族各取自己的量级。
        Duration familyTimeout = capability == ModelCapability.IMAGE ? IMAGE_TIMEOUT : timeout;
        ModelConfig config = switch (capability) {
            case IMAGE -> image(connection, familyTimeout);
            case AUDIO_SPEECH, AUDIO_TRANSCRIPTION -> audio(connection, familyTimeout);
            case CHAT -> text(connection, settings, familyTimeout, compactModel, promptCache);
        };
        HeaderTemplates templates = new HeaderTemplates(
                connection.dynamicHeaderTemplates(),
                compactModel == null ? Map.of() : compactModel.dynamicHeaderTemplates());
        return new RuntimeModel(config, connection.vision(), capability, templates);
    }

    private static TextModelConfig text(Connection connection, SettingsView settings, Duration timeout,
                                        CompactModel compactModel, PromptCacheOptions promptCache) {
        TextModelConfig config = TextModelConfig.builder()
                .baseUrl(connection.baseUrl()).apiKey(connection.apiKey()).modelName(connection.modelName())
                .protocol(connection.protocol()).supportsVision(connection.vision())
                .appendEndpoint(connection.appendEndpoint()).timeout(timeout)
                .headers(connection.staticHeaders())
                // 流式开关来自设置（未设置归一为 true）；两个「思考内容传不传」的开关保持恒 true。
                .stream(settings == null || settings.streamChat())
                .returnThinking(true).sendThinking(true)
                // 视觉行不做压缩：把图片配置塞进摘要请求只会让它读不到正文。
                .reuseModelForCompaction(true)
                .build();
        if (settings != null) {
            config.setMaxTokens(settings.maxTokens());
        }
        // 模型行不保存档位：本段先落全局设置，Agent 声明的档位再由调用方经
        // {@link #overrideReasoningEffort} 覆写；两者都没有就交由框架缺省。
        config.setReasoningEffort(settings == null ? null : settings.reasoningEffort());
        if (compactModel != null) {
            // 两个开关必须同进同退：只关 reuseModelForCompaction 而不给 compactModel，
            // 框架会报「压缩没有任何可用连接」，而不是悄悄换回对话模型。
            config.setReuseModelForCompaction(false);
            config.setCompactModel(new CompactModelConfig(compactModel.baseUrl(), compactModel.apiKey(),
                    compactModel.modelName(), compactModel.appendEndpoint(), compactModel.staticHeaders()));
        }
        if (promptCache != null) {
            // 思考模式仍交给框架按 reasoningEffort 推断，这里只带缓存三项。
            config.setAnthropicOptions(new com.summit.core.conf.AnthropicOptions(null, null,
                    promptCache.enabled(), promptCache.ttl(), promptCache.conversation()));
        }
        return config;
    }

    private static VisionModelConfig image(Connection connection, Duration timeout) {
        return VisionModelConfig.builder()
                .baseUrl(connection.baseUrl()).apiKey(connection.apiKey()).modelName(connection.modelName())
                .protocol(connection.protocol()).supportsVision(connection.vision())
                .appendEndpoint(connection.appendEndpoint()).timeout(timeout)
                .headers(connection.staticHeaders())
                .build();
    }

    private static AudioModelConfig audio(Connection connection, Duration timeout) {
        return AudioModelConfig.builder()
                .baseUrl(connection.baseUrl()).apiKey(connection.apiKey()).modelName(connection.modelName())
                .protocol(connection.protocol()).supportsVision(connection.vision())
                .appendEndpoint(connection.appendEndpoint()).timeout(timeout)
                .headers(connection.staticHeaders())
                .build();
    }
}
