# Windows twin of smoke-test.sh: creates a 20-recipient campaign and waits until it is COMPLETED.
param([string]$BaseUrl = "http://localhost:8080", [string]$ApiKey = "acme-dev-key")
$ErrorActionPreference = "Stop"

$health = Invoke-RestMethod "$BaseUrl/actuator/health"
if ($health.status -ne "UP") { throw "health is $($health.status)" }

$csv = Join-Path ([System.IO.Path]::GetTempPath()) "recipients-$([guid]::NewGuid()).csv"
$lines = @("recipientId,email,phone") + (1..20 | ForEach-Object { "r$_,user$_@example.com,+60123450{0:000}" -f $_ })
Set-Content -Path $csv -Value $lines -Encoding ascii

$metadata = '{"tenantId":"acme","name":"smoke test","channel":"EMAIL","template":"Hello from the smoke test"};type=application/json'
$json = & curl.exe -fsS -X POST "$BaseUrl/campaigns" -H "X-Api-Key: $ApiKey" -H "Idempotency-Key: smoke-$([DateTimeOffset]::UtcNow.ToUnixTimeSeconds())" `
    -F "metadata=$metadata" -F "file=@$csv;type=text/csv"
$id = ($json | ConvertFrom-Json).id
if (-not $id) { throw "no campaign id in response: $json" }
Write-Host "Created campaign $id"

for ($i = 1; $i -le 90; $i++) {
    $c = Invoke-RestMethod "$BaseUrl/campaigns/$id" -Headers @{ "X-Api-Key" = $ApiKey }
    Write-Host "  [$i] status=$($c.status) sent=$($c.sentCount)/$($c.totalRecipients)"
    if ($c.status -eq "COMPLETED") { Write-Host "SMOKE TEST PASSED"; Remove-Item $csv -ErrorAction SilentlyContinue; exit 0 }
    if ($c.status -eq "FAILED") { throw "campaign failed" }
    Start-Sleep -Seconds 2
}
throw "timed out waiting for COMPLETED"
