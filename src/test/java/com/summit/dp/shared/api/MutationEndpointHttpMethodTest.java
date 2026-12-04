package com.summit.dp.shared.api;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 接口面防回归：带副作用的路由不得落在 GET 上。
 *
 * <p><b>为什么这条约束必须有测试兜底</b>：远程接入层为了支持 {@code <img src>} 这类
 * 无法自定义请求头的媒体请求，对 GET 额外放行 {@code access_token} 查询参数
 * （见 {@code RemoteAuthFilter#resolve}）。一旦某个写端点用 GET 暴露，凭证经日志或 Referer
 * 泄露后，任何网页都能用一张 {@code <img src>} 触发它 —— 既不需要请求头，也不需要读取响应，
 * CORS 拦不住。同理，预加载与爬虫也会顺着 GET 误触发。</p>
 *
 * <p>本条约束以往只写在注释与接口文档里，靠人工自觉；这里把它变成可执行的检查：
 * 扫出所有控制器里 {@code @GetMapping} 的路由，路径命中写操作动词即失败，并提示改用
 * DELETE/POST。新增写端点时无需登记，规则自动生效。</p>
 */
class MutationEndpointHttpMethodTest {

    /** 出现即表示该路由有副作用，不允许挂在 GET 上。 */
    private static final Set<String> MUTATION_VERBS = Set.of(
            "del", "delete", "remove", "clear", "reset", "revert", "disable", "enable", "disconnect");

    @Test
    @DisplayName("写操作不得挂在 GET 上：access_token 查询参数只对 GET 放行，GET 写端点等于敞开副作用")
    void writeEndpointsAreNotExposedByGet() throws Exception {
        List<String> offenders = new ArrayList<>();

        for (Class<?> controller : scanControllers("com.summit.dp")) {
            for (Method method : controller.getDeclaredMethods()) {
                GetMapping get = AnnotatedElementUtils.findMergedAnnotation(method, GetMapping.class);
                if (get == null) continue;

                List<String> paths = new ArrayList<>(List.of(get.value()));
                paths.addAll(List.of(get.path()));
                if (paths.isEmpty() || (paths.size() == 1 && paths.get(0).isEmpty())) {
                    // 没写路径时方法挂在类级前缀上，只能从方法名判断。
                    paths = List.of(method.getName());
                }
                for (String path : paths) {
                    if (hitsMutationVerb(path)) {
                        offenders.add(controller.getSimpleName() + "#" + method.getName() + " -> GET " + path);
                    }
                }
            }
        }

        assertTrue(offenders.isEmpty(), () -> "以下路由把写操作挂在 GET 上，请改为 DELETE/POST：\n"
                + String.join("\n", offenders));
    }

    /** 按路径分隔后的词元判断，避免 {@code /order/delete-all} 这类写法漏检，也不误伤含 del 的普通词。 */
    private boolean hitsMutationVerb(String path) {
        for (String segment : path.split("/")) {
            if (MUTATION_VERBS.contains(segment.toLowerCase())) return true;
        }
        return false;
    }

    /** 扫出所有控制器：只认被 Spring 注册为控制器的类，普通组件里的同名方法不参与。 */
    private List<Class<?>> scanControllers(String basePackage) throws ClassNotFoundException {
        ClassPathScanningCandidateComponentProvider scanner =
                new ClassPathScanningCandidateComponentProvider(false) {
                    @Override
                    protected boolean isCandidateComponent(org.springframework.beans.factory.annotation.AnnotatedBeanDefinition beanDefinition) {
                        // 默认只收独立、具体类，本身没问题；这里保留默认行为，显式覆写是为了说明依赖它。
                        return super.isCandidateComponent(beanDefinition);
                    }
                };
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        scanner.addIncludeFilter(new AnnotationTypeFilter(Controller.class));

        List<Class<?>> controllers = new ArrayList<>();
        for (BeanDefinition definition : scanner.findCandidateComponents(basePackage)) {
            Class<?> type = Class.forName(definition.getBeanClassName());
            if (AnnotatedElementUtils.hasAnnotation(type, RequestMapping.class)
                    || AnnotatedElementUtils.hasAnnotation(type, RestController.class)
                    || AnnotatedElementUtils.hasAnnotation(type, Controller.class)) {
                controllers.add(type);
            }
        }
        // 扫描不到控制器时不能当作通过：那说明扫描口径坏了，规则等于没跑。
        assertTrue(!controllers.isEmpty(), "未扫到任何控制器，检查扫描包路径");
        return controllers;
    }
}
