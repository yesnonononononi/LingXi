# Register or unregister the LingXi install directory in the current user PATH.
# ASCII-only on purpose: powershell.exe 5.1 decodes BOM-less scripts with the ANSI codepage,
# so non-ASCII comments here would break the parse. The explanation lives in hooks.nsh.
param(
  [Parameter(Mandatory = $true)][ValidateSet('add', 'remove')][string]$Action,
  [Parameter(Mandatory = $true)][string]$Dir,
  [string]$Key = 'HKCU:\Environment'
)

$ErrorActionPreference = 'Stop'

if (-not (Test-Path -LiteralPath $Key)) { exit 2 }
$item = Get-Item -LiteralPath $Key
$raw = $item.GetValue('Path', $null, [Microsoft.Win32.RegistryValueOptions]::DoNotExpandEnvironmentNames)
# Read the raw (unexpanded) value and write it back with the same value kind, so a
# REG_EXPAND_SZ PATH keeps its %VARS% instead of being flattened to absolute paths.
$kind = [Microsoft.Win32.RegistryValueKind]::ExpandString
try { $kind = $item.GetValueKind('Path') } catch { }

$entries = @()
if ($raw) { $entries = @($raw -split ';' | Where-Object { $_ -ne '' }) }

$target = $Dir.TrimEnd('\')
if ($Action -eq 'add') {
  if ($entries -contains $target) { exit 0 }
  $entries += $target
} else {
  $kept = @($entries | Where-Object { $_ -ne $target })
  if ($kept.Count -eq $entries.Count) { exit 0 }
  $entries = $kept
}

# Set-ItemProperty reopens the key writable; SetValue on the read-only handle from Get-Item is refused.
Set-ItemProperty -LiteralPath $Key -Name 'Path' -Value ($entries -join ';') -Type $kind.ToString()

# Broadcast WM_SETTINGCHANGE so Explorer and newly spawned shells pick the change up.
$signature = @'
[DllImport("user32.dll", SetLastError = true, CharSet = CharSet.Unicode)]
public static extern System.IntPtr SendMessageTimeout(System.IntPtr hWnd, uint Msg, System.UIntPtr wParam, string lParam, uint fuFlags, uint uTimeout, out System.UIntPtr lpdwResult);
'@
$native = Add-Type -MemberDefinition $signature -Name 'NativeMethods' -Namespace 'LingXi' -PassThru
$result = [System.UIntPtr]::Zero
[void]$native::SendMessageTimeout([System.IntPtr]0xffff, 0x001A, [System.UIntPtr]::Zero, 'Environment', 2, 5000, [ref]$result)
exit 0
