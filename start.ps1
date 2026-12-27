$ErrorActionPreference='Stop'
Set-Location $PSScriptRoot
$env:JAVA_HOME="$HOME\.jdks\temurin-21"
if(!(Test-Path runtime)){New-Item runtime -ItemType Directory | Out-Null}
. ./database.ps1
. ./model.ps1
if(!(Test-Path backend/target/campus-1.0.0.jar)){
 Push-Location backend
 try{ & ./mvnw.cmd -ntp package -DskipTests; if($LASTEXITCODE){throw 'Build failed'}}finally{Pop-Location}
}
if(!(Get-NetTCPConnection -LocalPort 18761 -State Listen -ErrorAction SilentlyContinue)){
 $app=Start-Process "$env:JAVA_HOME\bin\java.exe" -WindowStyle Hidden -ArgumentList """-Djdk.net.unixdomain.tmpdir=$PSScriptRoot\runtime"" -Xmx512m -jar backend/target/campus-1.0.0.jar" -PassThru -RedirectStandardOutput "$PWD\runtime\spring.log" -RedirectStandardError "$PWD\runtime\error.log"
 $app.Id | Set-Content runtime/app.pid
 for($i=0;$i -lt 45;$i++){
   Start-Sleep 1
   if($app.HasExited){Get-Content runtime/spring.log -Tail 25;Get-Content runtime/error.log -Tail 8;throw 'Startup failed'}
   if(Select-String -Path runtime/spring.log -Pattern 'Started Campus' -Quiet){break}
 }
}
Write-Host 'http://127.0.0.1:18761/'
