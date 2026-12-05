param(
    [Parameter(Mandatory = $true)][string]$File,
    [string]$SourceName = 'so-tay-tu-vung'
)
$ErrorActionPreference = 'Stop'
$taskInput = (Resolve-Path -LiteralPath $File).Path
if (-not (Test-Path -LiteralPath $taskInput -PathType Leaf)) { throw 'Input must be a JSON file.' }
if ($SourceName -notmatch '^[a-z0-9][a-z0-9.-]{0,99}$') { throw 'Invalid source name.' }
Push-Location $PSScriptRoot
try {
    & ./mvnw.cmd -B -ntp -DskipTests package
    if ($LASTEXITCODE -ne 0) { throw 'Backend packaging failed.' }
    $taskJava = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin/java.exe' } else { 'java' }
    & $taskJava -jar target/backend-0.0.1-SNAPSHOT.jar '--server.address=127.0.0.1' '--server.port=0' '--spring.flyway.target=4' "--app.vocabulary.import-file=$taskInput" "--app.vocabulary.source-name=$SourceName" '--app.vocabulary.import-and-exit=true'
    if ($LASTEXITCODE -ne 0) { throw 'Vocabulary import failed.' }
} finally { Pop-Location }
