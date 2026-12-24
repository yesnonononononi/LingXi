package com.summit.lx.terminal.application.port;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Map;

/**
 * 伪终端进程创建端口，隔离底层原生库（{@code pty4j}）以便测试替换。
 */
public interface PtyProcessFactory {

    /**
     * 启动一个伪终端进程。
     *
     * @param request 启动参数
     * @return 伪终端句柄
     * @throws IOException 原生库加载或进程拉起失败
     */
    PtyHandle spawn(PtySpawnRequest request) throws IOException;

    /**
     * 伪终端启动参数。
     *
     * @param command     可执行文件与参数数组
     * @param environment 子进程环境变量
     * @param directory   工作目录
     * @param cols        初始列数
     * @param rows        初始行数
     */
    record PtySpawnRequest(
            String[] command,
            Map<String, String> environment,
            String directory,
            int cols,
            int rows
    ) {
    }

    /** 单个活跃伪终端句柄。 */
    interface PtyHandle {
        long pid();

        InputStream outputStream();

        OutputStream inputStream();

        void resize(int cols, int rows);

        int waitFor() throws InterruptedException;

        boolean isAlive();

        /** 强制清理整个子进程树并关闭底层流（幂等）。 */
        void terminateTree();
    }
}
