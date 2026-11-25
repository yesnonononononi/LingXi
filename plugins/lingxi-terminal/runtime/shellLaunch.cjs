/**
 * shell 的启动参数与编码环境：终端里中文乱码的唯一边界。
 *
 * <p>pty 管道本身是 UTF-8：ConPTY 的读写管道固定 UTF-8，node-pty 也按 UTF-8 解码，
 * 所以乱码不是前端 xterm 解错了，而是子进程按什么编码写字节。Windows 默认代码页是
 * 936（GBK）、POSIX 侧 locale 是 C —— Git for Windows 的 `ls` 会把中文文件名转成非
 * UTF-8 字节，再按 shell-escape 引号输出成 `'VLAN□□'$'\236'...` 那种鬼样子。</p>
 *
 * <p>两件事一起做才够：①环境里补 UTF-8 locale，让 MSYS/cygwin 那套工具按 UTF-8 输出；
 * ②把会话代码页切成 65001，让按「控制台代码页」编码的程序也写 UTF-8。只做①时代码页
 * 还是 936，这些程序照样吐 GBK 字节，进 UTF-8 管道还是乱码。</p>
 */
const UTF8_LOCALE = 'C.UTF-8';

/**
 * 补 UTF-8 locale；用户自己配了就不碰，有人就是要 GBK 跑旧脚本。
 *
 * <p>只写 `LANG`：`LC_ALL` 优先级更高，填了反而会把用户单独的 `LANG` 选择盖掉。</p>
 */
function buildSpawnEnv(baseEnv) {
  const env = {...baseEnv};
  if (!env.LANG && !env.LC_ALL) env.LANG = UTF8_LOCALE;
  return env;
}

/**
 * PowerShell 的起步脚本。三句各管一件事：控制台输出编码、往原生命令管道里送中文的编码
 * （5.1 默认 ASCII，直接把中文写成问号）、以及控制台代码页本身。
 */
const POWERSHELL_UTF8_SCRIPT = [
  '[Console]::OutputEncoding=[System.Text.Encoding]::UTF8',
  '$OutputEncoding=[System.Text.Encoding]::UTF8',
  'chcp 65001 > $null',
].join('; ');

/**
 * 各 shell 的参数。
 *
 * <p>`cmd` 用 `/K` 是因为代码页必须在会话里切（`chcp` 是内建命令），`>nul` 免得那行回显
 * 挤在第一个提示符前面；PowerShell 加 `-NoExit` 才是交互会话，否则 `-Command` 跑完就退。</p>
 *
 * <p>PowerShell 的 `-NoLogo`：每次启动都印一段版权横幅，进终端就是噪声。</p>
 */
function shellArgs(kind) {
  if (kind === 'cmd') return ['/K', 'chcp 65001>nul'];
  if (kind === 'pwsh' || kind === 'powershell') {
    return ['-NoLogo', '-NoExit', '-Command', POWERSHELL_UTF8_SCRIPT];
  }
  return [];
}

module.exports = {UTF8_LOCALE, buildSpawnEnv, shellArgs};
