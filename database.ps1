$ErrorActionPreference='Stop'
Set-Location $PSScriptRoot
$mysql='C:\Program Files\MySQL\MySQL Server 8.0\bin\mysqld.exe'
$path=(Resolve-Path runtime).Path
if (!(Test-Path "$path\db\mysql")) {
  & $mysql --no-defaults --initialize-insecure "--datadir=$path\db" --console
  if($LASTEXITCODE){throw 'Failed to initialize isolated database'}
}
if(!(Test-Path "$path\db.pass")){
  [guid]::NewGuid().ToString('N') | Set-Content "$path\db.pass" -Encoding ascii
}
$env:DB_PASS=(Get-Content "$path\db.pass").Trim()
if (Get-NetTCPConnection -LocalPort 23376 -State Listen -ErrorAction SilentlyContinue) {
  if(!(Test-Path "$path\mysql.pid") -or !(Get-Process -Id (Get-Content "$path\mysql.pid") -ErrorAction SilentlyContinue)){throw 'Port 23376 already in use'}
  return
}
$r=[guid]::NewGuid().ToString('N')
@"
ALTER USER 'root'@'localhost' IDENTIFIED BY '$r';
CREATE DATABASE IF NOT EXISTS campus CHARACTER SET utf8mb4;
CREATE USER IF NOT EXISTS 'campus'@'localhost' IDENTIFIED BY '$env:DB_PASS';
GRANT ALL ON campus.* TO 'campus'@'localhost';
"@ | Set-Content "$path\setup.sql" -Encoding ascii
$proc=Start-Process $mysql -WindowStyle Hidden -PassThru -ArgumentList @('--no-defaults', "--datadir=""$path\db""",'--bind-address=127.0.0.1','--port=23376','--mysqlx=OFF','--secure-file-priv=NULL',"--init-file=""$path\setup.sql""","--log-error=""$path\mysql.log""","--pid-file=""$path\mysql.pid""")
for($i=0;$i -lt 24;$i++){
  Start-Sleep -Milliseconds 500
  if($proc.HasExited){throw 'See runtime/mysql.log'}
  if(Get-NetTCPConnection -LocalPort 23376 -State Listen -ErrorAction SilentlyContinue){Remove-Item -LiteralPath "$path\setup.sql"; Write-Host 'Isolated MySQL ready';return}
}
throw 'MySQL timeout'

