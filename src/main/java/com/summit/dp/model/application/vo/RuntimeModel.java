package com.summit.dp.model.application.vo;

import com.summit.core.conf.ModelConfig;
import com.summit.core.model.ModelProtocol;
import com.summit.dp.model.domain.model.ModelCapability;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.user_configs.application.vo.SettingsView;

import java.time.Duration;

/** 连接参数与能力声明必须来自同一次配置读取，避免混用修改前后的模型。 */
public record RuntimeModel(ModelConfig config, boolean vision, ModelCapability capability) {

    /** 文本模型的常用形态：对话、工具调用与旁路压缩都落到这一支。 */
    public RuntimeModel(ModelConfig config, boolean vision) {
        this(config, vision, ModelCapability.CHAT);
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
     * <p>与 {@link ModelConfig.CompactModelConfig} 同形，但只在应用层内部流转，
     * 不把框架类型泄漏给调用方。</p>
     */
    public record CompactModel(String baseUrl, String apiKey, String modelName) {
    }

    /**
     * @param protocol     线路协议；由业务侧按模型配置给出，框架只认这一个事实，不从模型名猜
     * @param capability   这一行为哪种请求服务；生图按自己的超时量级取
     * @param compactModel 专用压缩模型；{@code null} 表示沿用对话模型
     * @param promptCache  前缀缓存开关；{@code null} 表示不下发 anthropicOptions（服务端按不缓存处理）
     */
    public static RuntimeModel create(String baseUrl, String apiKey, String modelName, ModelProtocol protocol,
                                      ModelCapability capability, boolean vision, SettingsView settings,
                                      Duration timeout, CompactModel compactModel, PromptCacheOptions promptCache) {
        boolean imageModel = capability == ModelCapability.IMAGE;
        // 流式开关来自设置（未设置归一为 true）。它是连接级属性：决定对话走 streaming 还是同步 invoker，
        // 与「思考内容是否回传」（returnThinking/sendThinking）无关，后者保持恒 true。
        boolean stream = settings == null || settings.streamChat();
        ModelConfig.ModelConfigBuilder builder = ModelConfig.builder().baseUrl(baseUrl).apiKey(apiKey)
                .modelName(modelName).protocol(protocol).stream(stream).returnThinking(true).sendThinking(true)
                // 视觉能力与工具闸门同源：模型配置里写明，框架侧注入与 read_image 的 fail-fast 判据一致。
                .supportsVision(vision)
                .reuseModelForCompaction(!imageModel)
                // 请求级配置会独立创建客户端，超时必须显式继承，避免落回 SDK 默认值。
                .timeout(imageModel ? Duration.ofMinutes(5) : timeout);
        if (settings != null) builder.maxTokens(settings.maxTokens()).reasoningEffort(settings.reasoningEffort());
        if (compactModel != null) {
            // 两个开关必须同进同退：只关 reuseModelForCompaction 而不给 compactModel，
            // 框架会退回「应用级 compact 配置」（yaml 里那套空 base-url），压缩直接失败。
            builder.reuseModelForCompaction(false)
                    .compactModel(new ModelConfig.CompactModelConfig(
                            compactModel.baseUrl(), compactModel.apiKey(), compactModel.modelName()));
        }
        if (promptCache != null) {
            // 思考模式仍交给框架按 reasoningEffort 推断，这里只带缓存三项。
            builder.anthropicOptions(new ModelConfig.AnthropicOptions(null, null,
                    promptCache.enabled(), promptCache.ttl(), promptCache.conversation()));
        }
        return new RuntimeModel(builder.build(), vision, capability == null ? ModelCapability.CHAT : capability);
    }
}
