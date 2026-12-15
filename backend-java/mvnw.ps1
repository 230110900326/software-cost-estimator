param([Parameter(ValueFromRemainingArguments = $true)][string[]]$MavenArgs)

$ErrorActionPreference = 'Stop'
$version = '3.9.11'
$distributionRoot = Join-Path $env:USERPROFILE ".m2\wrapper\dists\software-cost-estimator"
$mavenHome = Join-Path $distributionRoot "apache-maven-$version"

if (-not $env:JAVA_HOME) {
    $javaCommand = Get-Command java.exe -ErrorAction SilentlyContinue
    if ($javaCommand) {
        $env:JAVA_HOME = Split-Path (Split-Path $javaCommand.Source -Parent) -Parent
    }
}
if (-not $env:JAVA_HOME -or -not (Test-Path (Join-Path $env:JAVA_HOME 'bin\javac.exe'))) {
    throw 'Set JAVA_HOME to a JDK 17+ installation before running Maven.'
}
$env:PATH = "$(Join-Path $env:JAVA_HOME 'bin');$env:PATH"
$compilerVersion = (& (Join-Path $env:JAVA_HOME 'bin\javac.exe') -version 2>&1 | Out-String)
if ($compilerVersion -notmatch 'javac (?<major>\d+)') {
    throw 'Unable to determine the Java version from JAVA_HOME.'
}
if ([int]$Matches.major -lt 17) {
    throw "Spring Boot requires JDK 17 or newer. JAVA_HOME currently points to Java $($Matches.major)."
}

if (-not (Test-Path (Join-Path $mavenHome 'bin\mvn.cmd'))) {
    New-Item -ItemType Directory -Force -Path $distributionRoot | Out-Null
    $archive = Join-Path $distributionRoot "apache-maven-$version-bin.zip"
    Invoke-WebRequest -Uri "https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/$version/apache-maven-$version-bin.zip" -OutFile $archive
    Expand-Archive -LiteralPath $archive -DestinationPath $distributionRoot -Force
    Remove-Item -LiteralPath $archive
}

& (Join-Path $mavenHome 'bin\mvn.cmd') @MavenArgs
exit $LASTEXITCODE
