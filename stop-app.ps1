$ErrorActionPreference='Stop'
Set-Location $PSScriptRoot
foreach($part in 'app','model'){
 if(!(Test-Path "runtime/$part.pid")){continue}
 $number=[int](Get-Content "runtime/$part.pid")
 $p=Get-CimInstance Win32_Process -Filter "ProcessId=$number"
 if(!$p){continue}
 $ownJava=$part -eq 'app' -and $p.Name -eq 'java.exe' -and $p.CommandLine.Contains('backend/target/campus-1.0.0.jar') -and $p.CommandLine.Contains($PSScriptRoot)
 $ownModel=$part -eq 'model' -and $p.ExecutablePath -eq "$PSScriptRoot\runtime\llama\llama-server.exe" -and $p.CommandLine.Contains('18591')
 if($ownJava -or $ownModel){Stop-Process -Id $number; Write-Host "Stopped $part"}
}
Write-Host 'MySQL database remains running; no records changed.'

