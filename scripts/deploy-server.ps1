# 部署辅助脚本：读取 scripts/server-info.json，检查服务器或触发指定提交部署
# 说明：密码只用于本次命令，不写入任何文件
param(
    [ValidateSet("check", "deploy", "info")]
    [string]$Action = "check",
    [string]$Sha = "",
    [switch]$UsePassword
)

$ErrorActionPreference = "Stop"
$infoPath = Join-Path $PSScriptRoot "server-info.json"
if (-not (Test-Path $infoPath)) {
    throw "缺少服务器信息文件：$infoPath"
}
$info = Get-Content $infoPath -Raw -Encoding UTF8 | ConvertFrom-Json

$target = "$($info.user)@$($info.host)"
$port = if ($info.port) { $info.port } else { 22 }

if ($Action -eq "info") {
    $info | Format-List
    exit 0
}

# 使用密码认证时优先用 plink（PuTTY），否则用系统 OpenSSH 密钥认证
$plink = Get-Command plink.exe -ErrorAction SilentlyContinue
$plainPassword = $null
if ($UsePassword) {
    if (-not $plink) { throw "未找到 plink.exe，无法使用密码认证；请改用 SSH 密钥" }
    $secure = Read-Host "请输入服务器密码" -AsSecureString
    $plainPassword = [Runtime.InteropServices.Marshal]::PtrToStringAuto(
        [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure))
}

function Invoke-Remote([string]$Command, [switch]$AllowFailure) {
    if ($UsePassword) {
        & $plink.Source -ssh -P $port -batch -pw $plainPassword $target $Command
    } else {
        & ssh -p $port -o ConnectTimeout=15 -o BatchMode=yes $target $Command
    }
    if ($LASTEXITCODE -ne 0 -and -not $AllowFailure) {
        throw "远程命令执行失败（退出码 $LASTEXITCODE）：$Command"
    }
}

try {
    if ($Action -eq "check") {
        Write-Host "检查服务器环境：$target"
        Invoke-Remote "docker --version && docker compose version && uname -a"
    }
    elseif ($Action -eq "deploy") {
        if ($Sha -notmatch '^[0-9a-f]{40}$') { throw "请传入完整的 40 位提交 SHA" }
        Write-Host "部署提交 $Sha 到 $target"
        Invoke-Remote "bash '$($info.deployScript)' '$Sha'"
    }
}
finally {
    $plainPassword = $null
}
