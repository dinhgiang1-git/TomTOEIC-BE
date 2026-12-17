param([switch]$Package,[switch]$Public,[switch]$GrammarDecision,[switch]$GrammarFlash)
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
    if ($GrammarFlash -and ($GrammarDecision -or $Package)) { throw "GrammarFlash cannot be combined with GrammarDecision or Package." }
    if ($GrammarDecision) {
        if ($Public -or $Package) { throw "GrammarDecision is for local runs only." }
        if ([string]::IsNullOrWhiteSpace($env:GEMINI_API_KEY)) { throw "Missing GEMINI_API_KEY" }
    }
    if ($Public) {
        # Same-origin HTTPS tunnel/reverse-proxy profile; local .env.local remains suitable for localhost/LAN HTTP.
        $publicOrigin = if ($env:DEV_PUBLIC_ORIGIN) { $env:DEV_PUBLIC_ORIGIN.Trim().TrimEnd('/') } else { '' }
        if ([string]::IsNullOrWhiteSpace($publicOrigin) -or $publicOrigin -notmatch '^https://') {
            throw 'Set DEV_PUBLIC_ORIGIN (e.g. https://your-domain.example) in backend/.env.local or environment before using -Public.'
        }
        $env:ALLOWED_ORIGINS = $publicOrigin
        $env:COOKIE_SECURE = 'true'
        $env:COOKIE_SAME_SITE = 'Lax'
    }
    if (-not $env:DB_PASSWORD -or -not $env:JWT_SECRET) { throw 'Cần DB_PASSWORD và JWT_SECRET trong backend/.env.local hoặc biến môi trường.' }
    $taskMaven = Join-Path $PSScriptRoot 'mvnw.cmd'
    if ($Package) { & $taskMaven -B -ntp package }
    elseif ($GrammarDecision) {
        & $taskMaven spring-boot:run "-Dspring-boot.run.arguments=--app.grammar-ai.enabled=true --app.grammar-ai.provider=gemini-decision --app.grammar-ai.model=gemini-decision-2 --server.address=127.0.0.1"
    }
    elseif ($GrammarFlash) {
        & $taskMaven spring-boot:run "-Dspring-boot.run.arguments=--app.grammar-ai.provider=gemini --app.grammar-ai.model=gemini-2.5-flash-lite"
    }
    else { & $taskMaven spring-boot:run }
    if ($LASTEXITCODE -ne 0) { throw "Maven kết thúc với mã $LASTEXITCODE" }
} finally { Pop-Location }
