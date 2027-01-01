package com.summit.lx.workflow.application.chat;

import org.springframework.stereotype.Component;

/**
 * 后端构建环境说明：客户端自带的运行时是裁剪过的，不能拿来编译。
 *
 * <p>这条是踩出来的：{@code JAVA_HOME} 被指到客户端打包的 jlink 运行时
 * （安装目录下的 {@code resources/backend/runtime}）时，Maven 编到一半才报
 * {@code No such compiler 'javac'}，报错点在 plexus/guice 深处，看不出是 JDK 的问题，
 * 很容易被当成"代码坏了"或"依赖坏了"，白折腾半天。</p>
 *
 * <p>写进提示词是为了让动后端的会话一开始就排除掉这个可能，而不是等构建失败再从头查。
 * 与渲染语法段同一性质：都是「环境是什么样」的客观事实，不随用户偏好改变。</p>
 */
@Component
public class DevEnvironmentPrompt {

    /**
     * 后端构建环境段。
     *
     * <p>去尾换行：本段要参与分段拼接，带着自己的尾换行会多出一个空行。</p>
     */
    public static final String SECTION = """
            # Backend Build Environment

            The bundled runtime is a javac-less jlink image: `JAVA_HOME` needs a full local JDK or Maven fails with `No such compiler 'javac'` (`resources/backend/runtime`, `javac.exe`) — an environment issue, not a code issue.
            """.strip();

    /** 返回本段提示词正文；空串表示本次不注入。 */
    public String load() {
        return SECTION;
    }
}
