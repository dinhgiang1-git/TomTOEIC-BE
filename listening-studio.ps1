param([ValidateSet('export','validate-audio','import-audio')][string]$Mode,[Parameter(Mandatory)][string]$Path)
$ErrorActionPreference='Stop'
$taskPath=[IO.Path]::GetFullPath($Path)
Push-Location $PSScriptRoot
try{
 & ./mvnw.cmd -q -DskipTests compile dependency:build-classpath '-Dmdep.outputFile=target/listening-studio-classpath.txt' '-DincludeScope=runtime'
 if($LASTEXITCODE -ne 0){throw 'Compilation failed'}
 $taskJava=if($env:JAVA_HOME){Join-Path $env:JAVA_HOME 'bin/java.exe'}else{'java'}
 $taskClasspath=(Join-Path $PSScriptRoot 'target/classes')+[IO.Path]::PathSeparator+(Get-Content target/listening-studio-classpath.txt -Raw).Trim()
 & $taskJava -cp $taskClasspath com.tomtoeic.listening.ListeningStudioTool $Mode $taskPath
 if($LASTEXITCODE -ne 0){throw 'Listening Studio tool failed'}
}finally{Pop-Location}
