# Compiles with JAVA_HOME, or with the JDK bundled in IntelliJ, then runs the given command.
#   .\build.ps1 test
#   .\build.ps1 find video.mp4 --date 2026-06-14
#   .\build.ps1 simulate 40
#   .\build.ps1 locate --wav clip.wav --start 2026-01-01T12:00:00Z --flights flights.csv
$ErrorActionPreference = 'Stop'
$jdk = $env:JAVA_HOME
if (-not $jdk -or -not (Test-Path "$jdk\bin\javac.exe")) {
    $found = Get-ChildItem "$env:ProgramFiles\JetBrains\*\jbr\bin\javac.exe" -ErrorAction SilentlyContinue |
        Sort-Object LastWriteTime | Select-Object -Last 1
    if (-not $found) { throw 'No JDK found. Set JAVA_HOME.' }
    $jdk = $found.Directory.Parent.FullName
}
$out = Join-Path $PSScriptRoot 'out'
New-Item -ItemType Directory -Force $out | Out-Null
$src = Get-ChildItem "$PSScriptRoot\src" -Recurse -Filter *.java | ForEach-Object FullName
& "$jdk\bin\javac.exe" --release 21 -encoding UTF-8 -Xlint:all -d $out $src
if ($LASTEXITCODE -ne 0) { exit 1 }
$main = 'doppler.Main'
$rest = $args
if ($args.Count -gt 0 -and $args[0] -eq 'test') { $main = 'doppler.Tests'; $rest = @() }
$classPath = "$out;$PSScriptRoot\src\main\resources"
& "$jdk\bin\java.exe" "-Ddoppler.home=$PSScriptRoot" -cp $classPath $main $rest
exit $LASTEXITCODE