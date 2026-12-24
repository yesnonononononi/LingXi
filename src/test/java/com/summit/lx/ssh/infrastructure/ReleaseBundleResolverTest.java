package com.summit.lx.ssh.infrastructure;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.summit.lx.ssh.application.RemotePlatformProbe;
import com.summit.lx.ssh.application.ResolvedBundle;
import com.summit.lx.ssh.application.port.BackendBundleResolver.BundleResolveException;
import com.summit.lx.ssh.domain.model.RemoteDeployFailureCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReleaseBundleResolverTest {

    private static final String VERSION = "0.0.35";
    private static final RemotePlatformProbe.Platform LINUX_NO_JAVA =
            new RemotePlatformProbe.Platform("Linux", "x86_64", "linux-x64", "glibc", true, null);
    private static final RemotePlatformProbe.Platform LINUX_JAVA_21 =
            new RemotePlatformProbe.Platform("Linux", "x86_64", "linux-x64", "glibc", true, 21);

    @TempDir
    Path tempDir;

    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void downloadsVerifiesCachesAndStreamsCrossPlatformRuntime() throws Exception {
        KeyPair keyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        byte[] runtimeBytes = "fake-linux-runtime-tgz".getBytes(StandardCharsets.UTF_8);
        String runtimeSha = sha256(runtimeBytes);
        byte[] manifestBytes = manifestJson(VERSION, runtimeSha);
        byte[] sigBytes = sign(keyPair, manifestBytes);

        Path installDir = tempDir.resolve("install");
        writeLocalWinBundle(installDir);
        Path cacheRoot = tempDir.resolve("cache");

        String baseUrl = startMockServer(Map.of(
                "/v" + VERSION + "/bundles-manifest.json", manifestBytes,
                "/v" + VERSION + "/bundles-manifest.sig", sigBytes,
                "/v" + VERSION + "/backend-runtime-" + VERSION + "-linux-x64.tar.gz", runtimeBytes
        ));

        BundleReleaseProperties props = new BundleReleaseProperties(baseUrl, VERSION, 2, true);
        ReleaseBundleResolver resolver = new ReleaseBundleResolver(
                new BundleSignatureVerifier(keyPair.getPublic()),
                new BundleCacheStore(cacheRoot, installDir, props),
                new BundleReleaseHttpClient(props));

        ResolvedBundle first = resolver.resolve(LINUX_NO_JAVA);
        assertNotNull(first.runtimeLayer());
        assertEquals("rt-sha-linux", first.runtimeLayer().sha256());
        ByteArrayOutputStream streamed = new ByteArrayOutputStream();
        first.runtimeLayer().writer().writeTo(streamed);
        assertArrayEquals(runtimeBytes, streamed.toByteArray());

        // 关闭 HTTP 服务后再次解析必须命中本地缓存
        server.stop(0);
        server = null;
        ResolvedBundle cached = resolver.resolve(LINUX_NO_JAVA);
        assertNotNull(cached.runtimeLayer());
        assertEquals("rt-sha-linux", cached.runtimeLayer().sha256());
    }

    @Test
    void tamperedSignatureOrShaFailsClosedEvenWhenRemoteHasJava21() throws Exception {
        KeyPair signingKeys = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        KeyPair trustedKeys = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        byte[] runtimeBytes = "runtime-bytes".getBytes(StandardCharsets.UTF_8);
        byte[] manifestBytes = manifestJson(VERSION, sha256(runtimeBytes));
        byte[] badSig = sign(signingKeys, manifestBytes);

        Path installDir = tempDir.resolve("install-bad-sig");
        writeLocalWinBundle(installDir);

        String baseUrl = startMockServer(Map.of(
                "/v" + VERSION + "/bundles-manifest.json", manifestBytes,
                "/v" + VERSION + "/bundles-manifest.sig", badSig
        ));
        BundleReleaseProperties props = new BundleReleaseProperties(baseUrl, VERSION, 2, true);
        ReleaseBundleResolver resolver = new ReleaseBundleResolver(
                new BundleSignatureVerifier(trustedKeys.getPublic()),
                new BundleCacheStore(tempDir.resolve("cache-bad-sig"), installDir, props),
                new BundleReleaseHttpClient(props));

        BundleResolveException sigError = assertThrows(BundleResolveException.class,
                () -> resolver.resolve(LINUX_JAVA_21));
        assertEquals(RemoteDeployFailureCode.BUNDLE_VERIFY_FAILED, sigError.code());

        // 正确签名但 tar 字节被篡改：同样必须 fail-closed 并删掉临时文件
        server.stop(0);
        byte[] rightSig = sign(trustedKeys, manifestBytes);
        String badTarUrl = startMockServer(Map.of(
                "/v" + VERSION + "/bundles-manifest.json", manifestBytes,
                "/v" + VERSION + "/bundles-manifest.sig", rightSig,
                "/v" + VERSION + "/backend-runtime-" + VERSION + "-linux-x64.tar.gz", "corrupted".getBytes(StandardCharsets.UTF_8)
        ));
        BundleReleaseProperties badTarProps = new BundleReleaseProperties(badTarUrl, VERSION, 2, true);
        Path badTarCache = tempDir.resolve("cache-bad-tar");
        ReleaseBundleResolver badTarResolver = new ReleaseBundleResolver(
                new BundleSignatureVerifier(trustedKeys.getPublic()),
                new BundleCacheStore(badTarCache, installDir, badTarProps),
                new BundleReleaseHttpClient(badTarProps));

        BundleResolveException tarError = assertThrows(BundleResolveException.class,
                () -> badTarResolver.resolve(LINUX_JAVA_21));
        assertEquals(RemoteDeployFailureCode.BUNDLE_VERIFY_FAILED, tarError.code());
        assertTrue(Files.notExists(badTarCache.resolve("v" + VERSION)
                .resolve("backend-runtime-" + VERSION + "-linux-x64.tar.gz")));
    }

    @Test
    void missingReleaseFallsBackToSystemJavaOnlyWhenAvailable() throws Exception {
        KeyPair keyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        Path installDir = tempDir.resolve("install-404");
        writeLocalWinBundle(installDir);
        String baseUrl = startMockServer(Map.of());

        BundleReleaseProperties props = new BundleReleaseProperties(baseUrl, VERSION, 2, true);
        ReleaseBundleResolver resolver = new ReleaseBundleResolver(
                new BundleSignatureVerifier(keyPair.getPublic()),
                new BundleCacheStore(tempDir.resolve("cache-404"), installDir, props),
                new BundleReleaseHttpClient(props));

        ResolvedBundle fallback = resolver.resolve(LINUX_JAVA_21);
        assertNull(fallback.runtimeLayer(), "Release 404 且远端有 Java 21+ 时应退化为系统 Java");

        BundleResolveException missing = assertThrows(BundleResolveException.class,
                () -> resolver.resolve(LINUX_NO_JAVA));
        assertEquals(RemoteDeployFailureCode.BUNDLE_DOWNLOAD_FAILED, missing.code());
    }

    @Test
    void httpClientRejectsInsecureOrDisallowedHostsByDefault() {
        BundleReleaseProperties strict = new BundleReleaseProperties(null, null, 2, false);
        BundleReleaseHttpClient client = new BundleReleaseHttpClient(strict);
        assertThrows(IOException.class, () -> client.validateUrl(URI.create("http://github.com/a")));
        assertThrows(IOException.class, () -> client.validateUrl(URI.create("https://evil.example.com/a")));
        assertThrows(IOException.class, () -> client.validateUrl(URI.create("https://user@github.com/a")));
    }

    @Test
    void cachePruneKeepsLatestConfiguredVersions() throws Exception {
        Path cacheRoot = tempDir.resolve("prune-cache");
        for (int i = 1; i <= 4; i++) {
            Path dir = cacheRoot.resolve("v0.0." + i);
            Files.createDirectories(dir);
            Files.setLastModifiedTime(dir, FileTime.fromMillis(i * 10_000L));
        }
        BundleReleaseProperties props = new BundleReleaseProperties(null, null, 2, true);
        BundleCacheStore store = new BundleCacheStore(cacheRoot, tempDir, props);
        store.pruneOldVersions("0.0.4");

        assertTrue(Files.isDirectory(cacheRoot.resolve("v0.0.4")));
        assertTrue(Files.isDirectory(cacheRoot.resolve("v0.0.3")));
        assertTrue(Files.notExists(cacheRoot.resolve("v0.0.2")));
        assertTrue(Files.notExists(cacheRoot.resolve("v0.0.1")));
    }

    private String startMockServer(Map<String, byte[]> routes) throws IOException {
        Map<String, byte[]> table = new ConcurrentHashMap<>(routes);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", (HttpExchange exchange) -> {
            byte[] body = table.get(exchange.getRequestURI().getPath());
            if (body == null) {
                exchange.sendResponseHeaders(404, -1);
            } else {
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
            exchange.close();
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static void writeLocalWinBundle(Path installDir) throws IOException {
        Path stage = installDir.resolve("resources/backend");
        Files.createDirectories(stage.resolve("app"));
        Files.createDirectories(stage.resolve("runtime/bin"));
        Files.writeString(stage.resolve("manifest.json"), """
                {"schemaVersion":1,"version":"0.0.35","protocolVersion":1,"platform":"win-x64",
                 "appSha256":"local-app-sha","runtimeSha256":"local-rt-sha",
                 "hasRuntime":true,"hasAppcds":true,"jvmArgs":["-Xmx768m"]}
                """, StandardCharsets.UTF_8);
    }

    private static byte[] manifestJson(String version, String runtimeSha256) {
        return """
                {
                  "schemaVersion": 1,
                  "version": "%s",
                  "protocolVersion": 1,
                  "app": {
                    "file": "backend-app-%s.tar.gz",
                    "sha256": "%s",
                    "size": 10,
                    "appSha256": "app-sha-release"
                  },
                  "runtimes": [
                    {
                      "platform": "linux-x64",
                      "file": "backend-runtime-%s-linux-x64.tar.gz",
                      "sha256": "%s",
                      "size": 22,
                      "runtimeSha256": "rt-sha-linux",
                      "jdkVersion": "21.0.5",
                      "hasAppcds": false
                    }
                  ]
                }
                """.formatted(version, version, "a".repeat(64), version, runtimeSha256)
                .getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] sign(KeyPair pair, byte[] payload) throws Exception {
        Signature signer = Signature.getInstance("Ed25519");
        signer.initSign(pair.getPrivate());
        signer.update(payload);
        return Base64.getEncoder().encodeToString(signer.sign()).getBytes(StandardCharsets.UTF_8);
    }

    private static String sha256(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }
}
