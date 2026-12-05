param([switch]$Package)
$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
try {
    $envFile = Join-Path $PSScriptRoot '.env.local'
    if (Test-Path -LiteralPath $envFile) {
        foreach ($line in Get-Content -LiteralPath $envFile) {
            if ($line -match '^([A-Z][A-Z0-9_]*)=(.*)$') {
                [Environment]::SetEnvironmentVariable($Matches[1], $Matches[2], 'Process')
            }
        }
    }
    if (-not $env:DB_PASSWORD -or -not $env:JWT_SECRET) { throw 'Cần DB_PASSWORD và JWT_SECRET trong backend/.env.local hoặc biến môi trường.' }
    if ($Package) { & mvn -B -ntp package }
    else { & mvn spring-boot:run }
    if ($LASTEXITCODE -ne 0) { throw "Maven kết thúc với mã $LASTEXITCODE" }
} finally { Pop-Location }
