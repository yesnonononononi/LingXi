package com.summit.lx.ssh.infrastructure;

import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;

/**
 * Release 资产下载客户端：默认强制 HTTPS、禁用 userinfo、仅放行 GitHub Release 域名白名单，
 * 并关闭自动重定向以便对每一跳 {@code Location} 重新执行白名单校验（与 {@code updater.rs} 一致）。
 */
@Component
public class BundleReleaseHttpClient {

    private static final int MAX_REDIRECTS = 5;
    private static final Set<String> ALLOWED_HOSTS = Set.of(
            "github.com",
            "objects.githubusercontent.com",
            "release-assets.githubusercontent.com"
    );

    private final BundleReleaseProperties properties;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    public BundleReleaseHttpClient(BundleReleaseProperties properties) {
        this.properties = properties;
    }

    /** 远端返回 404 时单独抛出，便于上层区分「尚未发布」与「网络/校验异常」。 */
    public static final class NotFoundException extends IOException {
        public NotFoundException(String message) {
            super(message);
        }
    }

    @PreDestroy
    void close() {
        http.close();
    }

    /** 拉取小文件（清单与签名）的原字节。 */
    public byte[] fetchBytes(URI uri, Duration timeout) throws IOException {
        HttpResponse<InputStream> response = sendWithSafeRedirects(uri, timeout);
        try (InputStream body = response.body()) {
            return body.readAllBytes();
        }
    }

    /** 下载大文件（{@code .tar.gz}）到目标路径，避免整包驻留堆内存。 */
    public void downloadToFile(URI uri, Path destination, Duration timeout) throws IOException {
        HttpResponse<InputStream> response = sendWithSafeRedirects(uri, timeout);
        try (InputStream body = response.body()) {
            Files.copy(body, destination, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private HttpResponse<InputStream> sendWithSafeRedirects(URI initial, Duration timeout) throws IOException {
        URI current = initial;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            validateUrl(current);
            HttpRequest request = HttpRequest.newBuilder(current)
                    .timeout(timeout)
                    .header("User-Agent", "LingXi-Bundle-Resolver")
                    .GET()
                    .build();
            HttpResponse<InputStream> response;
            try {
                response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("下载被中断: " + current, e);
            }
            int status = response.statusCode();
            if (status == 200) {
                return response;
            }
            closeQuietly(response.body());
            if (status == 404) {
                throw new NotFoundException("Release 资产不存在（HTTP 404）: " + current);
            }
            if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                String location = response.headers().firstValue("Location").orElse(null);
                if (location == null || location.isBlank()) {
                    throw new IOException("重定向缺少 Location 头（HTTP " + status + "）: " + current);
                }
                current = current.resolve(location.trim());
                continue;
            }
            throw new IOException("下载失败（HTTP " + status + "）: " + current);
        }
        throw new IOException("重定向次数过多: " + initial);
    }

    void validateUrl(URI uri) throws IOException {
        if (properties.allowUnsafeBaseUrl()) {
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!scheme.equals("http") && !scheme.equals("https")) {
                throw new IOException("不支持的下载协议: " + uri);
            }
            return;
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"https".equals(scheme)) {
            throw new IOException("Release 下载只允许 HTTPS: " + uri);
        }
        if (uri.getRawUserInfo() != null && !uri.getRawUserInfo().isEmpty()) {
            throw new IOException("Release 下载地址不允许包含 userinfo: " + uri);
        }
        int port = uri.getPort();
        if (port != -1 && port != 443) {
            throw new IOException("Release 下载地址只允许默认 443 端口: " + uri);
        }
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (!ALLOWED_HOSTS.contains(host)) {
            throw new IOException("Release 下载域名不在白名单内: " + host);
        }
    }

    private static void closeQuietly(InputStream stream) {
        if (stream == null) {
            return;
        }
        try {
            stream.close();
        } catch (IOException ignored) {
            // 非 200 响应体丢弃即可
        }
    }
}
