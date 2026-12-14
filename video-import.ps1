param([ValidateSet('validate','import')][string]$Mode='validate',[Parameter(Mandatory)][string]$Path)
$ErrorActionPreference='Stop'
$taskPath=[IO.Path]::GetFullPath($Path)
Push-Location $PSScriptRoot
try {
 & ./mvnw.cmd -q -DskipTests compile dependency:build-classpath '-Dmdep.outputFile=target/video-import-classpath.txt' '-DincludeScope=runtime'
 if($LASTEXITCODE -ne 0){throw 'Compilation failed'}
 $taskJava=if($env:JAVA_HOME){Join-Path $env:JAVA_HOME 'bin/java.exe'}else{'java'}
 $taskClasspath=(Join-Path $PSScriptRoot 'target/classes')+[IO.Path]::PathSeparator+(Get-Content target/video-import-classpath.txt -Raw).Trim()
 & $taskJava -cp $taskClasspath com.tomtoeic.listening.VideoImportTool $Mode $taskPath
 if($LASTEXITCODE -ne 0){throw 'Video tool failed'}
} finally {Pop-Location}
