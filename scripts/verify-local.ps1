<#
.SYNOPSIS
  Runs everything that could not be executed in the authoring sandbox: the Testcontainers/RabbitMQ tests,
  the Docker image build, the full compose stack and an end-to-end smoke test.
.PARAMETER Benchmark
  After the smoke test, also run scripts/loadtest.py against the stack (needs Python 3).
.PARAMETER KeepRunning
  Leave the compose stack running at the end.
.EXAMPLE
  powershell -ExecutionPolicy Bypass -File scripts\verify-local.ps1
#>
param([switch]$Benchmark, [switch]$KeepRunning)
$ErrorActionPreference = "Stop"
Set-Location (Split-Path -Parent $PSScriptRoot)

function Step($text) { Write-Host "`n=== $text ===" -ForegroundColor Cyan }
function Run($file, $arguments) {
    & $file @arguments
    if ($LASTEXITCODE -ne 0) { throw "'$file $($arguments -join ' ')' failed with exit code $LASTEXITCODE" }
}

if (-not $env:JAVA_HOME -and (Test-Path "C:\Program Files\Java\jdk-21.0.10")) {
    $env:JAVA_HOME = "C:\Program Files\Java\jdk-21.0.10"
}
Step "Checking tools"
# mvnw uses JAVA_HOME when set, otherwise java on PATH: check that same java. An older JDK (e.g. 1.8) makes
# Maven fail later with UnsupportedClassVersionError in the checkstyle plugin, so stop early with a clear message.
$java = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME "bin\java.exe" } else { "java" }
$versionText = (cmd /c "`"$java`" -version 2>&1") -join "`n"   # via cmd: java -version writes to stderr
$major = 0
if ($versionText -match 'version "(\d+)(?:\.(\d+))?') {
    $major = if ($Matches[1] -eq "1") { [int]$Matches[2] } else { [int]$Matches[1] }   # "1.8.0_202" -> 8, "21.0.10" -> 21
}
if ($major -lt 21) {
    Write-Host $versionText
    throw "Java 21 or newer is required, but '$java' is Java $major. Set JAVA_HOME to a JDK 21+ (e.g. `$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21.0.10') and re-run."
}
Write-Host "Java $major ($java)"
Run "docker" @("version", "--format", "{{.Server.Version}}")
Run "docker" @("compose", "version")

Step "1/4  Maven verify including the docker-tagged tests (RabbitIT, Testcontainers)"
Run ".\mvnw.cmd" @("-B", "verify", "-Pdocker")

if ($Benchmark) { $env:SPRING_PROFILES_ACTIVE = "bench" }   # unlimited simulated provider, see application-bench.yml
Step "2/4  docker compose up (app + postgres + rabbitmq)"
Run "docker" @("compose", "up", "-d", "--build", "--wait", "--wait-timeout", "300")

try {
    Step "3/4  Smoke test"
    Run "powershell" @("-NoProfile", "-ExecutionPolicy", "Bypass", "-File", "scripts\smoke-test.ps1")

    if ($Benchmark) {
        Step "Benchmark (200000 rows over RabbitMQ, bench profile: simulated provider without the 100/min limit)"
        Run "python" @("scripts\loadtest.py", "--rows", "200000", "--base-url", "http://localhost:8080", "--api-key", "acme-dev-key")
    }
    Write-Host "`nALL CHECKS PASSED" -ForegroundColor Green
}
finally {
    if ($KeepRunning) { Write-Host "Stack left running: http://localhost:8080 (RabbitMQ UI http://localhost:15672, guest/guest)" }
    else { Step "4/4  docker compose down"; & docker compose down -v }
}
