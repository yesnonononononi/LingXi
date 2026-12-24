package com.summit.lx.ssh.application.port;

import com.summit.lx.ssh.application.RemotePlatformProbe;
import com.summit.lx.ssh.application.ResolvedBundle;
import com.summit.lx.ssh.domain.model.RemoteDeployFailureCode;

/**
 * 按远端平台解析可部署后端产物的端口（本机随包 → 本地验签缓存 → GitHub Release 验签下载 → 系统 Java 21+ 退化）。
 */
public interface BackendBundleResolver {

    ResolvedBundle resolve(RemotePlatformProbe.Platform remotePlatform) throws BundleResolveException;

    /** 带机器可读失败码的产物解析异常。 */
    final class BundleResolveException extends Exception {

        private final RemoteDeployFailureCode code;

        public BundleResolveException(RemoteDeployFailureCode code, String message) {
            super(message);
            this.code = code;
        }

        public BundleResolveException(RemoteDeployFailureCode code, String message, Throwable cause) {
            super(message, cause);
            this.code = code;
        }

        public RemoteDeployFailureCode code() {
            return code;
        }
    }
}
