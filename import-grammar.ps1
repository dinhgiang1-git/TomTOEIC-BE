param([string]$Folder,[string]$File,[string]$Catalog,[string]$Book,[ValidateSet('inspect','verify','import')][string]$Mode='import')
$ErrorActionPreference='Stop'
if([bool]$Folder -eq [bool]$File){throw 'Choose either Folder or File.'}
if($File -and (-not $Catalog -or -not $Book)){throw 'Standalone File requires Catalog and Book.'}
$taskNames=@('APP_GRAMMAR_IMPORT_FOLDER','APP_GRAMMAR_IMPORT_FILE','APP_GRAMMAR_CATALOG_FILE','APP_GRAMMAR_BOOK_SLUG');$taskPrevious=@{}
foreach($name in $taskNames){$taskPrevious[$name]=[Environment]::GetEnvironmentVariable($name,'Process')}
$taskFolder=if($Folder){(Resolve-Path -LiteralPath $Folder).Path}else{$null}
$taskFile=if($File){(Resolve-Path -LiteralPath $File).Path}else{$null}
$taskCatalog=if($Catalog){(Resolve-Path -LiteralPath $Catalog).Path}else{$null}
Push-Location $PSScriptRoot
try{
    & ./mvnw.cmd -B -ntp compile dependency:build-classpath '-Dmdep.outputFile=target/grammar-import-classpath.txt' '-DincludeScope=runtime'
    if($LASTEXITCODE -ne 0){throw 'Backend compilation failed.'}
    $taskJava=if($env:JAVA_HOME){Join-Path $env:JAVA_HOME 'bin/java.exe'}else{'java'}
    $taskClasspath=(Join-Path $PSScriptRoot 'target/classes')+[IO.Path]::PathSeparator+(Get-Content target/grammar-import-classpath.txt -Raw).Trim()
    $env:APP_GRAMMAR_IMPORT_FOLDER=$taskFolder;$env:APP_GRAMMAR_IMPORT_FILE=$taskFile;$env:APP_GRAMMAR_CATALOG_FILE=$taskCatalog;$env:APP_GRAMMAR_BOOK_SLUG=$Book
    # Plain JDBC CLI; no application, HTTP, Flyway, AI or workers.
    & $taskJava -cp $taskClasspath com.tomtoeic.grammar.GrammarBookTool $Mode
    if($LASTEXITCODE -ne 0){throw 'Grammar book tool failed.'}
}finally{foreach($name in $taskNames){[Environment]::SetEnvironmentVariable($name,$taskPrevious[$name],'Process')};Pop-Location}
