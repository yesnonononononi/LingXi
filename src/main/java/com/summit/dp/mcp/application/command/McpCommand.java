package com.summit.dp.mcp.application.command;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.summit.dp.mcp.domain.model.McpAuth;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * Mcp 应用层命令。
 * <p>超时用毫秒传递，与接口层入参形态一致；转 {@link java.time.Duration} 由应用层统一完成。</p>
 */
@Data
public class McpCommand {
    private Long id;
    private String name;
    private String transport;
    /** http 系传输的端点；stdio 传输可不传 */
    private String url;
    /** 请求头；值等于 {@code McpVO.MASKED_VALUE} 时表示保持库中原值不变 */
    private Map<String, String> headers;
    /** stdio 启动命令（argv 风格） */
    private List<String> command;
    /** stdio 环境变量；值等于 {@code McpVO.MASKED_VALUE} 时表示保持库中原值不变 */
    private Map<String, String> env;
    /** 服务描述，随提示词下发给模型；由业务用户填写 */
    private String description;
    /** 认证方式；null 表示保持库中原值（新增时为未配置认证） */
    private McpAuth auth;
    /** 初始化超时，毫秒；null 表示走缺省 */
    private Long initializationTimeout;
    /** 执行超时，毫秒；null 表示走缺省 */
    private Long executionTimeout;

    /**
     * 下面这组字段按<b>显式传入才变更</b>处理：四个「客户端容错」参数，再加图片转发开关
     * {@code allowImages}。
     *
     * <p><b>为什么不能无条件覆盖</b>：{@code /mcp/update} 不只服务设置页的全量表单，
     * 还服务「只切启停」这类局部更新（会话输入栏开关、手机遥控器）。无条件覆盖会把调用方
     * 根本没提的协议版本、健康检查参数一起清空 —— 用户只是想停一个服务，配置却被抹了。</p>
     *
     * <p>但它们的 {@code null} 又确有语义（前者回到客户端库默认，后者回到本应用缺省即转发），
     * 不能用「null = 保持原值」。
     * 判据放在 setter 里留痕：Jackson 走的是同一批 setter，因此「显式传 null」与
     * 「压根没传」在反序列化后虽同为 null，到达应用层时已被区分开。
     * 手写 setter 后 Lombok 不再生成同名方法，不存在两条赋值入口。</p>
     */
    @JsonSetter("protocolVersion")
    public void setProtocolVersion(String protocolVersion) {
        this.protocolVersion = protocolVersion;
        this.protocolVersionPresent = true;
    }

    /** 显式协议版本，如 {@code 2025-11-25}；null 表示不钉版本（走客户端库协议探测） */
    private String protocolVersion;
    private boolean protocolVersionPresent;

    @JsonSetter("autoHealthCheck")
    public void setAutoHealthCheck(Boolean autoHealthCheck) {
        this.autoHealthCheck = autoHealthCheck;
        this.autoHealthCheckPresent = true;
    }

    /** 自动健康检查开关；null 表示沿用客户端库默认 */
    private Boolean autoHealthCheck;
    private boolean autoHealthCheckPresent;

    @JsonSetter("healthCheckInterval")
    public void setHealthCheckInterval(Long healthCheckInterval) {
        this.healthCheckInterval = healthCheckInterval;
        this.healthCheckIntervalPresent = true;
    }

    /** 健康检查间隔，毫秒；null 表示沿用客户端库默认 */
    private Long healthCheckInterval;
    private boolean healthCheckIntervalPresent;

    @JsonSetter("reconnectInterval")
    public void setReconnectInterval(Long reconnectInterval) {
        this.reconnectInterval = reconnectInterval;
        this.reconnectIntervalPresent = true;
    }

    /** 重连间隔，毫秒；null 表示沿用客户端库默认 */
    private Long reconnectInterval;
    private boolean reconnectIntervalPresent;

    @JsonSetter("allowImages")
    public void setAllowImages(Boolean allowImages) {
        this.allowImages = allowImages;
        this.allowImagesPresent = true;
    }

    /** 是否把该服务返回的图片转发给模型；null 表示回到「未设置」（转发） */
    private Boolean allowImages;
    private boolean allowImagesPresent;

    private Integer maxOutput;
    private Integer status;
    /** 记录归属：HOST = 宿主自建（内置浏览器、插件 MCP 网关）；不传或 USER = 用户手配。仅新增时生效 */
    private String source;
}
