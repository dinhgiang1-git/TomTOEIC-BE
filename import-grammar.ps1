param([Parameter(Mandatory = $true)][string]$Folder)
$ErrorActionPreference = 'Stop'
$taskInput = (Resolve-Path -LiteralPath $Folder).Path
if (-not (Test-Path -LiteralPath $taskInput -PathType Container)) { throw 'Input must be a folder.' }
$taskPreviousFolder = $env:APP_GRAMMAR_IMPORT_FOLDER
Push-Location $PSScriptRoot
try {
    & ./mvnw.cmd -B -ntp compile dependency:build-classpath '-Dmdep.outputFile=target/grammar-import-classpath.txt' '-DincludeScope=runtime'
    if ($LASTEXITCODE -ne 0) { throw 'Backend compilation failed.' }
    $taskJava = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin/java.exe' } else { 'java' }
    $taskClasspath = (Join-Path $PSScriptRoot 'target/classes') + [IO.Path]::PathSeparator + (Get-Content target/grammar-import-classpath.txt -Raw).Trim()
    $env:APP_GRAMMAR_IMPORT_FOLDER = $taskInput
    & $taskJava -cp $taskClasspath com.tomtoeic.BackendApplication '--server.address=127.0.0.1' '--server.port=0' '--spring.flyway.target=8' '--app.grammar.import-and-exit=true'
    if ($LASTEXITCODE -ne 0) { throw 'Grammar import failed.' }
} finally { $env:APP_GRAMMAR_IMPORT_FOLDER = $taskPreviousFolder; Pop-Location }
