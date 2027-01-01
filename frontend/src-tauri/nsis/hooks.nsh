; 从旧版 Electron 安装平滑升级到 Tauri：卸载旧版程序但完整保留 %APPDATA%\LingXi 用户数据。
; 优先从注册表读取旧版 electron-builder 写入的 UninstallString（兼容用户自定义安装目录），
; 若未命中则回退检查默认目录 %LOCALAPPDATA%\Programs\LX\Uninstall LX.exe。
!macro NSIS_HOOK_PREINSTALL
  StrCpy $R0 ""
  ; electron-builder (per-user) 注册表键名通常为 appId (com.lingxi.lx) 或带 GUID
  ReadRegStr $R0 HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\com.lingxi.lx" "UninstallString"
  StrCmp $R0 "" 0 _lx_run_reg_uninstall

  ; 回退检查默认 per-user 安装路径
  IfFileExists "$LOCALAPPDATA\Programs\LX\Uninstall LX.exe" _lx_run_default_uninstall _lx_done_legacy_uninstall

_lx_run_reg_uninstall:
  DetailPrint "检测到旧版客户端（注册表路径），正在平滑迁移..."
  ExecWait '$R0 /S'
  Goto _lx_done_legacy_uninstall

_lx_run_default_uninstall:
  DetailPrint "检测到旧版客户端（默认路径），正在平滑迁移..."
  ExecWait '"$LOCALAPPDATA\Programs\LX\Uninstall LX.exe" /S _?=$LOCALAPPDATA\Programs\LX'

_lx_done_legacy_uninstall:

  ; 随包资源里有两个「扫目录」读出来的集合：`resources\plugins`（内置插件 zip，启动时解包成内置插件列表）
  ; 与 `resources\skills`（随包技能目录）。安装器只覆盖同名文件、从不删上一版多出来的文件，于是这一版
  ; 下架的内置插件会留在老机器上继续被列成内置项 —— 内置项的界面没有卸载入口，用户自己清不掉。
  ; 先按模板同款口径确认运行中的客户端已关闭（静默安装强杀、界面模式问用户；用户取消就在这里中止，
  ; 不会带着被删空的 resources 继续装），再整目录删掉，由本次安装重新落一份。
  !insertmacro CheckIfAppIsRunning "$INSTDIR\${MAINBINARYNAME}.exe" "${PRODUCTNAME}"
  RMDir /r "$INSTDIR\resources\plugins"
  RMDir /r "$INSTDIR\resources\skills"
!macroend

; 随包 lx CLI 启动器：把 resources\scripts\lx.cmd 拷到安装根目录，脚本里按「按需下载的运行时 → 宿主 node」
; 的优先顺序解析解释器，两者都缺时提示到应用设置里下载前置依赖。卸载时随安装目录一起清除。
!macro NSIS_HOOK_POSTINSTALL
  CopyFiles /SILENT "$INSTDIR\resources\scripts\lx.cmd" "$INSTDIR\lx.cmd"

  ; 把安装目录登记进当前用户 PATH，让 `lx` 直接敲得动；脚本抬头在 resources\scripts\lx-path.ps1。
  ; 幂等：PATH 里已有本目录就直接退出；写回保留原值类型，不把 %VAR% 拍平。
  ExecWait 'powershell -NoProfile -ExecutionPolicy Bypass -File "$INSTDIR\resources\scripts\lx-path.ps1" -Action add -Dir "$INSTDIR"' $1
  StrCmp $1 0 _lx_path_added
  DetailPrint "lx 命令注册失败（powershell 退出码 $1），可直接调用 $INSTDIR\lx.cmd"
  _lx_path_added:
!macroend

; 卸载前把安装目录从 PATH 摘掉，不留指向已删除目录的死条目；
; 启动器是安装时拷进去的，卸载器不会自己清，得手动删。
!macro NSIS_HOOK_PREUNINSTALL
  Delete "$INSTDIR\lx.cmd"
  ExecWait 'powershell -NoProfile -ExecutionPolicy Bypass -File "$INSTDIR\resources\scripts\lx-path.ps1" -Action remove -Dir "$INSTDIR"' $1
!macroend
