package com.summit.lx.shared;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code lingxi.home} 单根隔离的守卫。
 *
 * <p>远端部署与 AppCDS 训练都只传 {@code --lingxi.home=<根>} 来换掉整个后端的落盘位置，
 * 所以基础档里每一个路径属性都必须由这个根派生。新加一个写死 {@code ${user.home}} 或绝对路径的
 * 属性，在这里就会红 —— 否则那样的目录会悄悄留在真实用户目录里。</p>
 */
class LingxiHomeIsolationTest {

    /** 安装目录，属于「程序在哪」而不是「状态放哪」，刻意不从 {@code lingxi.home} 派生。 */
    private static final String APPLICATION_DIRECTORY = "lingxi.sandbox.application-directory";
    private static final List<String> PATH_SEGMENTS =
            List.of("dir", "path", "directory", "state-directory", "location");

    @TempDir
    Path root;

    @Test
    void everyRuntimePathDerivesFromLingxiHome() throws Exception {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("user.home", "/elsewhere/home")
                .withProperty("user.dir", "/elsewhere/work");
        loadYaml(environment, "application");

        String home = root.toString().replace('\\', '/');
        environment.setProperty("lingxi.home", home);

        List<String> keys = pathKeys(yamlKeys("application"));
        assertTrue(keys.size() > 10, "路径属性清单过短，扫描口径可能失效: " + keys);
        for (String key : keys) {
            String resolved = environment.getProperty(key);
            assertTrue(resolved != null, "属性没有取值: " + key);
            assertTrue(Path.of(resolved).normalize().startsWith(root),
                    key + " 没有落在 lingxi.home 内: " + resolved);
        }
    }

    @Test
    void developmentProfileOnlyRebasesHome() throws Exception {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("user.home", "/elsewhere/home")
                .withProperty("user.dir", root.toString().replace('\\', '/'));
        // 真实启动顺序里 profile 档优先级高于基础档：先加开发档，再让基础档垫底
        loadYaml(environment, "application-dev");
        loadYaml(environment, "application");

        Path developmentRoot = root.resolve(".lingxi").resolve("development");
        assertEquals(developmentRoot, Path.of(environment.getProperty("lingxi.home")));
        for (String key : pathKeys(yamlKeys("application"))) {
            String resolved = environment.getProperty(key);
            assertTrue(Path.of(resolved).normalize().startsWith(developmentRoot),
                    key + " 在开发档下没有跟着 lingxi.home 走: " + resolved);
        }
    }

    @Test
    void developmentProfileDeclaresNoPathsOfItsOwn() throws Exception {
        // 开发档只允许写 lingxi.home；一旦有人再手抄一串子路径，两份清单必然漂移
        List<String> keys = new ArrayList<>(yamlKeys("application-dev"));
        keys.sort(null);
        assertEquals(List.of("lingxi.home", "server.port", "spring.datasource.url"), keys);
    }

    private static List<String> pathKeys(List<String> keys) {
        List<String> matched = new ArrayList<>();
        for (String key : keys) {
            if (APPLICATION_DIRECTORY.equals(key)) {
                continue;
            }
            String last = key.substring(key.lastIndexOf('.') + 1);
            if (PATH_SEGMENTS.contains(last)) {
                matched.add(key);
            }
        }
        matched.sort(null);
        return matched;
    }

    @SuppressWarnings("unchecked")
    private static List<String> yamlKeys(String name) throws Exception {
        List<PropertySource<?>> sources = new YamlPropertySourceLoader()
                .load(name, new ClassPathResource(name + ".yaml"));
        assertEquals(1, sources.size(), "一个 yaml 只应产出单个属性源: " + name);
        Object source = sources.get(0).getSource();
        assertTrue(source instanceof Map, "yaml 属性源不是扁平 Map: " + name);
        return List.copyOf(((Map<String, Object>) source).keySet());
    }

    private static void loadYaml(MockEnvironment environment, String name) throws Exception {
        new YamlPropertySourceLoader().load(name, new ClassPathResource(name + ".yaml"))
                .forEach(source -> environment.getPropertySources().addLast(source));
    }
}
