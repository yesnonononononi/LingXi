package com.summit.lx.provider.domain.model;

import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.model.ModelHeaderTemplates;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.Map;

/**
 * 模型提供商配置预设。
 *
 * <p>同一模型名可能来自不同提供商，{@code model_config.provider_config_id} 指向本对象，
 * 用于在下拉与配置页区分来源；模型选择本身仍以 {@code model_id} 为准。</p>
 */
@AllArgsConstructor
@NoArgsConstructor
@Getter
public class ProviderConfig {

    public static final int NAME_MAX_LENGTH = 100;
    public static final int ICON_MAX_LENGTH = 200;
    public static final int BASE_URL_MAX_LENGTH = 500;
    /** 基础地址的版本段：框架按它判定地址能否补操作路径。 */
    public static final String BASE_URL_VERSION = "/v1";

    private Long id;
    private String name;
    /** 内置图标 key、emoji 或图片 URL；为空时前端用名称首字兜底 */
    private String icon;
    /** 该提供商下模型的 Base URL 缺省值 */
    private String baseUrl;
    /** 提供商级 API 密钥缺省值 */
    private String apiKey;
    /** 展示排序，小的在前 */
    private Integer sortOrder;
    /** 提供商级默认自定义请求头（支持静态值与 {{sessionId}}/{{rootSessionId}}/{{executionId}} 模板） */
    private Map<String, String> headers;

    public ProviderConfig(Long id, String name, String icon, String baseUrl, String apiKey, Integer sortOrder) {
        this(id, name, icon, baseUrl, apiKey, sortOrder, Map.of());
    }

    public void changeName(String name) {
        throwIf(name == null || name.isBlank(), "提供商名称不能为空");
        throwIf(name.trim().length() > NAME_MAX_LENGTH, "提供商名称不能超过 " + NAME_MAX_LENGTH + " 个字符");
        this.name = name.trim();
    }

    public void changeIcon(String icon) {
        throwIf(icon != null && icon.trim().length() > ICON_MAX_LENGTH,
                "提供商图标不能超过 " + ICON_MAX_LENGTH + " 个字符");
        this.icon = icon == null || icon.isBlank() ? null : icon.trim();
    }

    /**
     * API 基础地址：到版本段 {@code /v1} 为止，不带具体请求路径。
     *
     * <p>请求路径由框架按「协议 + 用途」拼，业务侧不再存完整对话端点：同一个提供商的对话、生图、
     * 语音只是路径不同。模型行需要指向代理或自带路径的网关时，在那里单独覆盖完整端点。</p>
     */
    public void changeBaseUrl(String baseUrl) {
        throwIf(baseUrl != null && baseUrl.trim().length() > BASE_URL_MAX_LENGTH,
                "API Base URL 不能超过 " + BASE_URL_MAX_LENGTH + " 个字符");
        this.baseUrl = normalizeBaseUrl(baseUrl);
    }

    /**
     * 基础地址的唯一形态：去尾斜杠，并以 {@code /v1} 结尾。
     *
     * <p>版本段是协议级常量，不是对用户路径的猜：缺了它请求会落到站点根，多了具体路径则说明填错了位置
     * （那是模型行该填的完整端点）。两种情形在这里一次说清，运行时不救场。</p>
     *
     * @return 到手即用的基础地址；空值返回 {@code null}
     */
    public static String normalizeBaseUrl(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) return null;
        String base = baseUrl.trim().replaceAll("/+$", "");
        if (base.endsWith(BASE_URL_VERSION)) return base;
        if (base.contains(BASE_URL_VERSION + "/")) {
            throw new ClientException("API Base URL 请填写到 " + BASE_URL_VERSION
                    + " 为止，不要带具体请求路径；完整端点请在模型配置里单独填写: " + baseUrl.trim());
        }
        return base + BASE_URL_VERSION;
    }

    public void changeApiKey(String apiKey) {
        this.apiKey = apiKey;
    }

    public void changeSortOrder(Integer sortOrder) {
        this.sortOrder = sortOrder == null ? 0 : sortOrder;
    }

    public void changeHeaders(Map<String, String> headers) {
        this.headers = ModelHeaderTemplates.normalizeForStorage(headers, false);
    }

    public Map<String, String> getHeaders() {
        return headers == null ? Map.of() : headers;
    }

    /** 接口固定返回前 20% + *** + 后 20%，与模型密钥同一掩码规则。 */
    public String getMaskedApiKey() {
        if (apiKey == null || apiKey.isEmpty()) return apiKey;
        int length = apiKey.codePointCount(0, apiKey.length());
        int visible = length / 5;
        int prefixEnd = apiKey.offsetByCodePoints(0, visible);
        int suffixStart = apiKey.offsetByCodePoints(0, length - visible);
        return apiKey.substring(0, prefixEnd) + "***" + apiKey.substring(suffixStart);
    }

    private void throwIf(boolean condition, String err) {
        if (condition) throw new ClientException(err);
    }
}
