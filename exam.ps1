param([ValidateSet('validate','import')][string]$Mode='validate',[Parameter(Mandatory)][string]$Path,[switch]$AllowPublish)
$ErrorActionPreference='Stop'
$taskPath=[IO.Path]::GetFullPath($Path)
Push-Location $PSScriptRoot
try{
 & ./mvnw.cmd -q -DskipTests compile dependency:build-classpath '-Dmdep.outputFile=target/exam-classpath.txt' '-DincludeScope=runtime'
 if($LASTEXITCODE -ne 0){throw 'Compilation failed'}
 $taskJava=if($env:JAVA_HOME){Join-Path $env:JAVA_HOME 'bin/java.exe'}else{'java'}
 $taskClasspath=(Join-Path $PSScriptRoot 'target/classes')+[IO.Path]::PathSeparator+(Get-Content target/exam-classpath.txt -Raw).Trim()
 $taskArgs=@('-cp',$taskClasspath,'com.tomtoeic.exam.ExamImportRunner',$Mode,$taskPath)
 if($AllowPublish){$taskArgs+='--allow-publish'}
 & $taskJava @taskArgs
 if($LASTEXITCODE -ne 0){throw 'Exam tool failed'}
}finally{Pop-Location}
