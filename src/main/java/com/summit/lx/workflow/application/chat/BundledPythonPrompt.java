package com.summit.lx.workflow.application.chat;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * 随包 Python 说明：告诉模型「宿主没有 Python 时，安装目录里还有一份可用的」以及它在哪。
 *
 * <p>解决的是这类死角：用户机器上没装 Python，harness 又没有 Python 这条能力边界的说明，
 * 模型只能默认「这台机器跑不了 Python」，于是把本可以用标准库脚本解决的问题退回给用户自己动手。
 * 反过来，只说「有 Python」而不给路径，模型会去猜 {@code python} 在 PATH 上 —— 随包解释器
 * 不进 PATH，猜不到就等于没有。</p>
 *
 * <p>与产品文档段同一性质：位置是安装目录决定的客观事实，由启动器经
 * {@code lingxi.sandbox.application-directory} 传入，不塞进用户可改的
 * {@code lingxi.system-prompt} —— 改偏好的人不该顺手把这条能力说明删掉。</p>
 */
@Component
public class BundledPythonPrompt {

    /** 打包态：桌面安装包将随包解释器落到这里（相对安装根目录）。 */
    static final String PACKAGED_PYTHON_DIRECTORY = "resources/python";

    /** 开发态：构建脚本的暂存目录，相对仓库根目录（开发态的 application-directory 就是仓库根）。 */
    static final String SOURCE_PYTHON_DIRECTORY = "frontend/build/python";

    /** 随包解释器可执行文件。 */
    static final String PYTHON_EXE = "python.exe";

    /** 本机解析出的解释器绝对路径；null 表示这份安装没有随包 Python，本段不注入。 */
    private final String pythonPath;

    /** 非 Spring 场景（委派链路的 {@code defaults()}、单测）用：没有安装位置，本段不注入。 */
    public BundledPythonPrompt() {
        this(null);
    }

    @Autowired
    public BundledPythonPrompt(@Value("${lingxi.sandbox.application-directory:}") String applicationDirectory) {
        this.pythonPath = resolvePythonPath(applicationDirectory);
    }

    /** 返回本段提示词正文；空串表示本次不注入。 */
    public String load() {
        return pythonPath == null ? "" : render(pythonPath);
    }

    /**
     * 随包 Python 段。
     *
     * <p>三条都是踩得到的：宿主有 Python 时别抢它的位；缺库时 {@code pip install --user} 要写用户目录，
     * 受沙箱档位约束；{@code ._pth} 隔离模式下 {@code PYTHONPATH} 不生效，加搜索路径只能写在脚本里。
     * 去尾换行：本段要参与分段拼接，带着自己的尾换行会多出一个空行。</p>
     */
    private static String render(String pythonPath) {
        return """
                # Bundled Python

                The client bundles a Python 3.13 distribution (official embeddable package, standard library and pip only) so scripts can still run when no host Python is available:
                `%s`

                - Prefer the host's full Python installation when available (use it if `python --version` succeeds); treat the bundled interpreter as a fallback only.
                - If third-party packages are missing, run `%s -m pip install --user <package>`: installing to user site-packages writes to the user directory
                  and is allowed only under FULL_FILESYSTEM_ACCESS. It runs in isolated mode where `PYTHONPATH` has no effect; add search paths via `sys.path.insert` inside the script.
                - It resides inside the installation directory; do not install packages or write files into that directory.
                """.formatted(pythonPath, pythonPath).strip();
    }

    /**
     * 按两种真实布局找解释器：打包态 {@code resources/python}，开发态 {@code frontend/build/python}。
     *
     * <p>两处都不在就返回 null —— 那说明拿到的目录既不是安装目录也不是仓库根（或这次打包没带 Python），
     * 此时整段不注入：给一个必然找不到的绝对路径比不说更糟，模型会照着跑、失败，然后开始全盘搜索。</p>
     */
    private static String resolvePythonPath(String applicationDirectory) {
        if (applicationDirectory == null || applicationDirectory.isBlank()) {
            return null;
        }
        Path root = Path.of(applicationDirectory).toAbsolutePath().normalize();
        for (String directory : List.of(PACKAGED_PYTHON_DIRECTORY, SOURCE_PYTHON_DIRECTORY)) {
            Path candidate = root.resolve(directory).resolve(PYTHON_EXE);
            if (Files.isRegularFile(candidate)) {
                return candidate.toString();
            }
        }
        return null;
    }
}
