# 在已启动本机数据库并打包后运行。模型凭据只通过当前会话传入独立 Java 子进程。
$ErrorActionPreference = 'Stop'
if (!$env:MODEL_BASE -or !$env:MODEL_KEY -or !$env:MODEL_NAME) {
    throw '请先在当前会话设置 MODEL_BASE、MODEL_KEY 和 MODEL_NAME。'
}
$base = [Uri]$env:MODEL_BASE
if (!$base.IsAbsoluteUri -or $base.UserInfo -or $base.Query -or $base.Fragment -or
    (!$base.IsLoopback -and $base.Scheme -ne 'https')) {
    throw '外部 MODEL_BASE 请使用不带凭据、参数或片段的 HTTPS 地址。'
}
if (Get-NetTCPConnection -LocalPort 18765 -State Listen -ErrorAction SilentlyContinue) {
    throw '评测端口 18765 已被占用。'
}
Push-Location $PSScriptRoot
$service = $null
try {
    $java = "$HOME\.jdks\temurin-21\bin\java.exe"
    $jar = (Resolve-Path 'backend/target/campus-1.0.0.jar').Path
    $info = New-Object System.Diagnostics.ProcessStartInfo
    $info.FileName = $java
    $info.WorkingDirectory = $PSScriptRoot
    $info.Arguments = """-Djdk.net.unixdomain.tmpdir=$PSScriptRoot\runtime"" -Xmx512m -jar ""$jar"" --server.address=127.0.0.1 --server.port=18765 --spring.sql.init.mode=never --campus.redis-enabled=false"
    $info.UseShellExecute = $false
    $info.CreateNoWindow = $true
    $info.EnvironmentVariables['CAMPUS_AGENT_MODE'] = 'full'
    $info.EnvironmentVariables['DB_PASS'] = (Get-Content 'runtime/db.pass' -Raw).Trim()
    $info.EnvironmentVariables['DB_HOST'] = '127.0.0.1'
    $info.EnvironmentVariables['DB_PORT'] = '23376'
    $info.RedirectStandardOutput = $true
    $info.RedirectStandardError = $true
    $service = [Diagnostics.Process]::Start($info)
    $out = $service.StandardOutput.ReadToEndAsync()
    $err = $service.StandardError.ReadToEndAsync()
    $ready = $false
    for ($second = 0; $second -lt 50; $second++) {
        if ($service.HasExited) { throw '完整模式启动失败，请检查模型配置和本机数据库。' }
        try {
            $ready = (Invoke-WebRequest 'http://127.0.0.1:18765/' -UseBasicParsing -TimeoutSec 2).StatusCode -eq 200
            if ($ready) { break }
        } catch { Start-Sleep -Milliseconds 800 }
    }
    if (!$ready) { throw '完整模式启动超时。' }
    $runner = New-Object System.Diagnostics.ProcessStartInfo
    $runner.FileName = (Get-Command node.exe).Source
    $runner.WorkingDirectory = $PSScriptRoot
    $runner.UseShellExecute = $false
    $runner.Arguments = 'backend/eval.mjs --full'
    foreach ($key in 'MODEL_KEY','MODEL_BASE','MODEL_NAME','DB_PASS') { $runner.EnvironmentVariables.Remove($key) }
    $evaluation = [Diagnostics.Process]::Start($runner)
    $evaluation.WaitForExit()
    if ($evaluation.ExitCode) { throw '评测未全部通过，请查看执行结果。' }
} finally {
    if ($service -and !$service.HasExited) {
        $service.Kill()
        $service.WaitForExit()
    }
    Pop-Location
}
