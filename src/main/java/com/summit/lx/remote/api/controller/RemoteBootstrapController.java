package com.summit.lx.remote.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.lx.remote.application.RemoteBootstrapService;
import com.summit.lx.remote.application.RemoteChallengeService;
import com.summit.lx.remote.application.RemoteIdentity;
import com.summit.lx.remote.application.RemoteIdentityService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;

/**
 * 建立信任的四个匿名端点。
 *
 * <p>顺序即协议：<b>认后端 → 接入 → 领挑战 → 换令牌</b>。前三个都是「还没有令牌的人也必须有」
 * 的动作，第四个产出的令牌才用于所有业务请求。</p>
 *
 * <p>它们全都不需要凭证，因此每个都必须自带防护：接入码一次性且可用失败限流，
 * 挑战串一次性且带有效期，令牌签发只在验签通过后发生。</p>
 */
@Slf4j
@RestController
@RequestMapping("/remote")
@Tag(name = "远程接入握手", description = "后端身份、设备接入、挑战与令牌签发")
public class RemoteBootstrapController {

    private final RemoteBootstrapService bootstrapService;
    private final RemoteIdentityService identityService;

    public RemoteBootstrapController(RemoteBootstrapService bootstrapService, RemoteIdentityService identityService) {
        this.bootstrapService = bootstrapService;
        this.identityService = identityService;
    }

    /**
     * 后端身份：客户端在接入前先取它，用于核对「这里是不是我以为的那台后端」。
     *
     * <p>指纹变了就说明后端换了签署密钥或被冒充，客户端必须停下来让用户确认，
     * 而不是继续把凭证交出去。</p>
     *
     * <p>{@code hostId} 是另一个用途：客户端与自己的机器标识比较，相等即说明后端跑在同一台机器上，
     * 目录选择可以直接用本地文件框。</p>
     */
    @Operation(summary = "后端身份与指纹")
    @GetMapping("/identity")
    public Result<IdentityVO> identity() {
        RemoteIdentity current = identityService.current();
        return Result.success(new IdentityVO(current.instanceId(), current.fingerprint(), current.hostId(),
                current.appVersion(), current.protocolVersion()));
    }

    /** 用一次性接入码登记本设备，并直接拿到第一张令牌。 */
    @Operation(summary = "设备接入")
    @PostMapping("/bootstrap")
    public Result<RemoteBootstrapService.BootstrapResult> bootstrap(@RequestBody BootstrapRequest request,
                                                                  HttpServletRequest httpRequest) {
        return Result.success(bootstrapService.bootstrap(httpRequest.getRemoteAddr(),
                request.code(), request.deviceName(), request.kind(), request.publicKey()));
    }

    /** 领一个一次性挑战串，交给本地私钥签名。 */
    @Operation(summary = "领取挑战串")
    @PostMapping("/auth/challenge")
    public Result<ChallengeVO> challenge(@RequestBody ChallengeRequest request, HttpServletRequest httpRequest) {
        RemoteChallengeService.Issued issued =
                bootstrapService.challenge(httpRequest.getRemoteAddr(), request.deviceId());
        return Result.success(new ChallengeVO(issued.value(), issued.expiresAt()));
    }

    /** 以签名换令牌。 */
    @Operation(summary = "签名换取访问令牌")
    @PostMapping("/auth/token")
    public Result<RemoteBootstrapService.TokenResult> token(@RequestBody TokenRequest request,
                                                           HttpServletRequest httpRequest) {
        return Result.success(bootstrapService.handshake(httpRequest.getRemoteAddr(), request.deviceId(),
                request.challenge(), request.signature()));
    }

    /**
     * 后端身份。
     *
     * @param instanceId      实例标识；客户端按它归档凭证
     * @param fingerprint     签署密钥指纹；客户端记入类似 known_hosts 的记录
     * @param hostId          后端所在机器的标识（{@code null} 表示取不到）；与客户端自己的机器标识相等即同机
     * @param appVersion      后端应用版本号；界面据此提示「远端可升级」，不用于兼容性判定
     * @param protocolVersion 接入协议版本号；客户端只按它判断能不能连这台后端
     */
    public record IdentityVO(String instanceId, String fingerprint, String hostId,
                             String appVersion, int protocolVersion) {
    }

    /**
     * 接入请求。
     *
     * @param code       服务端展示的 6 位接入码
     * @param deviceName 这台设备的展示名
     * @param kind       {@code DESKTOP} / {@code MOBILE}
     * @param publicKey  Ed25519 公钥（X.509 DER 的 Base64），由设备本地生成
     */
    public record BootstrapRequest(String code, String deviceName, String kind, String publicKey) {
    }

    /**
     * 挑战请求。
     *
     * @param deviceId 设备标识
     */
    public record ChallengeRequest(String deviceId) {
    }

    /**
     * 挑战串。
     *
     * @param challenge 随机文本，用设备私钥对它签名
     * @param expiresAt 过期时刻
     */
    public record ChallengeVO(String challenge, Instant expiresAt) {
    }

    /**
     * 换令牌请求。
     *
     * @param deviceId  设备标识
     * @param challenge 上一响应里的挑战串原文
     * @param signature 对挑战串 UTF-8 字节的 Ed25519 签名（Base64）
     */
    public record TokenRequest(String deviceId, String challenge, String signature) {
    }
}
