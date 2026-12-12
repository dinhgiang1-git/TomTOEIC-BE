param(
    [Parameter(Mandatory = $true)][string]$File,
    [ValidateSet('inspect','verify','import')][string]$Mode = 'import'
)
$ErrorActionPreference = 'Stop'
$taskInput = (Resolve-Path -LiteralPath $File).Path
if (-not (Test-Path -LiteralPath $taskInput -PathType Leaf)) { throw 'Input must be a JSON file.' }
Push-Location $PSScriptRoot
$taskPreviousFile = $env:APP_VOCABULARY_BOOK_IMPORT_FILE
try {
    & ./mvnw.cmd -B -ntp compile dependency:build-classpath '-Dmdep.outputFile=target/vocabulary-import-classpath.txt' '-DincludeScope=runtime'
    if ($LASTEXITCODE -ne 0) { throw 'Backend compilation failed.' }
    $taskJava = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin/java.exe' } else { 'java' }
    $taskClasspath = (Join-Path $PSScriptRoot 'target/classes') + [IO.Path]::PathSeparator + (Get-Content -LiteralPath target/vocabulary-import-classpath.txt -Raw).Trim()
    # Preserve Vietnamese paths; this CLI never starts Spring Boot/HTTP/Flyway or fetches media.
    $env:APP_VOCABULARY_BOOK_IMPORT_FILE = $taskInput
    & $taskJava -cp $taskClasspath com.tomtoeic.vocabulary.VocabularyBookTool $Mode
    if ($LASTEXITCODE -ne 0) { throw 'Vocabulary book tool failed.' }
} finally { $env:APP_VOCABULARY_BOOK_IMPORT_FILE = $taskPreviousFile; Pop-Location }
