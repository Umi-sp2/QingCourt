$ErrorActionPreference='Stop'
Push-Location "$PSScriptRoot\backend"
$previousPass=$env:DB_PASS
$previousJava=$env:JAVA_HOME
try {
    $env:JAVA_HOME="$HOME\.jdks\temurin-21"
    $env:DB_PASS=(Get-Content -LiteralPath "$PSScriptRoot\runtime\db.pass" -Raw).Trim()
    & .\mvnw.cmd -ntp -B '-Dtest=PromotionRaceIT' test
    if ($LASTEXITCODE) { throw 'PromotionRaceIT failed' }
} finally {
    $env:DB_PASS=$previousPass
    $env:JAVA_HOME=$previousJava
    Pop-Location
}
