param([ValidateSet('export','validate','import','status')][string]$Mode,[string]$Book,[string]$Lesson,[Alias('Folder')][string]$Pack,[string]$Output,[switch]$ApplyMigration)
$ErrorActionPreference='Stop'
if(-not $Mode){throw 'Mode required.'}
if($Mode -eq 'export' -and -not $Book){throw 'export requires Book.'}
if($Mode -in @('import','validate') -and -not $Pack){throw 'Pack file or folder required.'}
$taskNames=@('STUDIO_BOOK','STUDIO_LESSON','STUDIO_PACK','STUDIO_OUTPUT','STUDIO_APPLY_MIGRATION');$taskPrevious=@{}
foreach($name in $taskNames){$taskPrevious[$name]=[Environment]::GetEnvironmentVariable($name,'Process')}
$taskPack=if($Pack){(Resolve-Path -LiteralPath $Pack).Path}else{$null}
$taskOutput=if($Output){[IO.Path]::GetFullPath($Output)}else{$null}
Push-Location $PSScriptRoot
try{
 & ./mvnw.cmd -q -DskipTests compile dependency:build-classpath '-Dmdep.outputFile=target/grammar-import-classpath.txt' '-DincludeScope=runtime'
 if($LASTEXITCODE -ne 0){throw 'Compilation failed.'}
 $taskJava=if($env:JAVA_HOME){Join-Path $env:JAVA_HOME 'bin/java.exe'}else{'java'}
 $taskClasspath=(Join-Path $PSScriptRoot 'target/classes')+[IO.Path]::PathSeparator+(Get-Content target/grammar-import-classpath.txt -Raw).Trim()
 $env:STUDIO_BOOK=$Book;$env:STUDIO_LESSON=$Lesson;$env:STUDIO_PACK=$taskPack;$env:STUDIO_OUTPUT=$taskOutput;$env:STUDIO_APPLY_MIGRATION=if($ApplyMigration){'true'}else{'false'}
 & $taskJava -cp $taskClasspath com.tomtoeic.grammar.GrammarStudioTool $Mode
 if($LASTEXITCODE -ne 0){throw 'Grammar Studio operation failed.'}
}finally{foreach($name in $taskNames){[Environment]::SetEnvironmentVariable($name,$taskPrevious[$name],'Process')};Pop-Location}
