$ErrorActionPreference='Stop'
Set-Location $PSScriptRoot
# Explicit model settings take priority over the bundled CPU server.
if ($env:MODEL_BASE -or $env:CAMPUS_AGENT_MODE -eq 'full') { return }
if(!(Test-Path runtime/llama/llama-server.exe) -or !(Test-Path runtime/qwen.gguf)){return}
if(!(Get-NetTCPConnection -LocalPort 18591 -State Listen -ErrorAction SilentlyContinue)){
 $model=Start-Process -FilePath "$PWD\runtime\llama\llama-server.exe" -ArgumentList '-m runtime/qwen.gguf --host 127.0.0.1 --port 18591 --alias qwen3 -c 4096 -t 4 -np 1 --jinja --reasoning off' -WindowStyle Hidden -PassThru -RedirectStandardError "$PWD\runtime\inference.log" -RedirectStandardOutput "$PWD\runtime\model-out.log"
 $model.Id | Set-Content runtime/model.pid
 Start-Sleep 3
 if($model.HasExited){throw 'check runtime/inference.log'}
}
$env:MODEL_BASE='http://127.0.0.1:18591/v1'
