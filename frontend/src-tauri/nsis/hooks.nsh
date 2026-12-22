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
!macroend

; 随包 lx CLI 的启动器：写在安装目录，用 %~dp0 相对定位随包 node 与 CLI 产物，
; 卸载时随安装目录一起清除，不往 PATH 或系统目录留任何东西。
!macro NSIS_HOOK_POSTINSTALL
  FileOpen $0 "$INSTDIR\lx.cmd" w
  FileWrite $0 '@echo off$\r$\n'
  FileWrite $0 'setlocal$\r$\n'
  FileWrite $0 '"%~dp0resources\node\node.exe" "%~dp0resources\lx-cli\index.js" %*$\r$\n'
  FileWrite $0 'exit /b %ERRORLEVEL%$\r$\n'
  FileClose $0

  ; 把安装目录登记进当前用户 PATH，让 `lx` 直接敲得动；脚本抬头在 resources\scripts\lx-path.ps1。
  ; 幂等：PATH 里已有本目录就直接退出；写回保留原值类型，不把 %VAR% 拍平。
  ExecWait 'powershell -NoProfile -ExecutionPolicy Bypass -File "$INSTDIR\resources\scripts\lx-path.ps1" -Action add -Dir "$INSTDIR"' $1
  StrCmp $1 0 _lx_path_added
  DetailPrint "lx 命令注册失败（powershell 退出码 $1），可直接调用 $INSTDIR\lx.cmd"
  _lx_path_added:
!macroend

; 卸载前把安装目录从 PATH 摘掉，不留指向已删除目录的死条目；
; 启动器是运行时生成的，卸载器不会自己清，得手动删。
!macro NSIS_HOOK_PREUNINSTALL
  Delete "$INSTDIR\lx.cmd"
  ExecWait 'powershell -NoProfile -ExecutionPolicy Bypass -File "$INSTDIR\resources\scripts\lx-path.ps1" -Action remove -Dir "$INSTDIR"' $1
!macroend
