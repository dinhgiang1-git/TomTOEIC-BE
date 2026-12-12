param([switch]$Package,[switch]$Public)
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
    if ($Public) {
        # Same-origin HTTPS Cloudflare profile; local .env.local remains suitable for LAN HTTP.
        $env:ALLOWED_ORIGINS='https://dinhgiang1.xyz'
        $env:COOKIE_SECURE='true'
        $env:COOKIE_SAME_SITE='Lax'
    }
    if (-not $env:DB_PASSWORD -or -not $env:JWT_SECRET) { throw 'Cần DB_PASSWORD và JWT_SECRET trong backend/.env.local hoặc biến môi trường.' }
    $taskMaven = Join-Path $PSScriptRoot 'mvnw.cmd'
    if ($Package) { & $taskMaven -B -ntp package }
    else { & $taskMaven spring-boot:run }
    if ($LASTEXITCODE -ne 0) { throw "Maven kết thúc với mã $LASTEXITCODE" }
} finally { Pop-Location }
