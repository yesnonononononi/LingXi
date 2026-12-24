package com.summit.lx.remote.application;

import com.summit.lx.shared.build.AppBuildInfo;
import com.summit.lx.shared.host.HostIdentity;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 后端身份的组装点：实例标识 + 签署密钥指纹 + 机器标识 + 版本。
 *
 * <p>事实来源不同（落盘实例文件、密钥库、操作系统、构建期清单），组装放在应用层，
 * 控制器只负责把它转成对外契约，不再自己拼视图。</p>
 */
@Service
@RequiredArgsConstructor
public class RemoteIdentityService {

    private final RemoteInstance instance;
    private final RemoteSigningKeyStore signingKeys;
    private final HostIdentity hostIdentity;

    /** 当前后端身份；{@code hostId} 可能为 {@code null}（机器标识不可得）。 */
    public RemoteIdentity current() {
        return new RemoteIdentity(instance.id(), signingKeys.fingerprint(), hostIdentity.id(),
                AppBuildInfo.version(), AppBuildInfo.PROTOCOL_VERSION);
    }
}
