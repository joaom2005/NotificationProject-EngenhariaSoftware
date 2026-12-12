<#
.SYNOPSIS
Creates a batch of CONSOLE notifications through the notification API.
.EXAMPLE
.\Test-NotificationLoad.ps1 -Count 1000 -Parallel 20
.EXAMPLE
.\Test-NotificationLoad.ps1 -Count 500 -AccessToken $token
#>
[CmdletBinding()]
param(
    [ValidateRange(1, 10000)]
    [int]$Count = 1000,

    [ValidateRange(1, 100)]
    [int]$Parallel = 20,

    [uri]$ApiUrl = 'http://localhost:8080/api/v1/notifications',

    [uri]$TokenUrl = 'http://localhost:8082/realms/notifications/protocol/openid-connect/token',

    [ValidateSet('CLIENT_A', 'CLIENT_B', 'CLIENT_C')]
    [string]$ClientId = 'CLIENT_A',

    [string]$AccessToken = $env:NOTIFICATION_ACCESS_TOKEN,

    [string]$ReportDirectory = '.'
)

$ErrorActionPreference = 'Stop'
$OutputEncoding = [System.Text.UTF8Encoding]::new($false)
$curl = Get-Command curl.exe, curl -CommandType Application -ErrorAction SilentlyContinue |
    Select-Object -First 1
if (-not $curl) {
    throw 'Install curl 7.66 or later with support for --parallel.'
}

if ([string]::IsNullOrWhiteSpace($AccessToken)) {
    $secret = $env:NOTIFICATION_CLIENT_SECRET
    if ([string]::IsNullOrWhiteSpace($secret)) {
        $secureSecret = Read-Host "Keycloak client secret for $ClientId" -AsSecureString
        $secret = [System.Net.NetworkCredential]::new('', $secureSecret).Password
    }

    $tokenResponse = Invoke-RestMethod -Uri $TokenUrl -Method Post -TimeoutSec 30 `
        -ContentType 'application/x-www-form-urlencoded' -Body @{
            grant_type = 'client_credentials'
            client_id = $ClientId
            client_secret = $secret
        }
    $AccessToken = $tokenResponse.access_token
}
if ($AccessToken -notmatch '^[A-Za-z0-9._~+/-]+=*$') {
    throw 'Expected a raw OAuth access token.'
}

function Quote-CurlConfigValue([string]$Value) {
    '"' + $Value.Replace('\', '\\').Replace('"', '\"') + '"'
}

$run = 'LOAD-' + [guid]::NewGuid().ToString('N').Substring(0, 12)
$directory = New-Item -ItemType Directory -Path $ReportDirectory -Force
$csv = Join-Path $directory.FullName "$run.csv"
$temp = Join-Path ([System.IO.Path]::GetTempPath()) $run
New-Item -ItemType Directory -Path $temp | Out-Null
$priorities = @('LOW', 'NORMAL', 'HIGH')

try {
    # Give each transfer its own response file so responses can arrive in any order.
    # Pass curl's configuration via stdin so the token stays out of command arguments.
    $config = for ($i = 1; $i -le $Count; $i++) {
        $body = @{
            subject = "$run-$i"
            message = 'Notification worker load test'
            channel = 'CONSOLE'
            priority = $priorities[($i - 1) % $priorities.Count]
            recipients = @()
        } | ConvertTo-Json -Compress

        if ($i -gt 1) { 'next' }
        'silent'
        'show-error'
        'connect-timeout = 5'
        'max-time = 30'
        'url = ' + (Quote-CurlConfigValue $ApiUrl.AbsoluteUri)
        'header = "Content-Type: application/json"'
        'header = ' + (Quote-CurlConfigValue "Authorization: Bearer $AccessToken")
        'data-binary = ' + (Quote-CurlConfigValue $body)
        'output = ' + (Quote-CurlConfigValue (Join-Path $temp "$i.json"))
        'write-out = "' + $i + ' %{http_code}\n"'
    }

    Write-Host "Submitting $Count CONSOLE notifications ($run), up to $Parallel at once..."
    $stopwatch = [System.Diagnostics.Stopwatch]::StartNew()
    $responseLines = $config | & $curl.Source --disable --parallel --parallel-max $Parallel --config -
    $curlExitCode = $LASTEXITCODE
    $stopwatch.Stop()

    $httpStatus = @{}
    foreach ($line in $responseLines) {
        if ($line -match '^(\d+) (\d{3})$') {
            $httpStatus[[int]$Matches[1]] = $Matches[2]
        }
    }

    $rows = for ($i = 1; $i -le $Count; $i++) {
        $status = $httpStatus[$i]
        $id = $null
        if ($status -eq '202') {
            $responsePath = Join-Path $temp "$i.json"
            if (Test-Path -LiteralPath $responsePath) {
                try {
                    $id = (Get-Content -LiteralPath $responsePath -Raw | ConvertFrom-Json).id
                }
                catch {
                    Write-Warning "Invalid response for $run-$i"
                }
            }
        }

        [pscustomobject]@{
            Subject = "$run-$i"
            Priority = $priorities[($i - 1) % $priorities.Count]
            HttpStatus = $status
            Id = $id
        }
    }

    $rows | Export-Csv -LiteralPath $csv -NoTypeInformation -Encoding UTF8
    $accepted = @($rows | Where-Object { $_.HttpStatus -eq '202' -and $_.Id }).Count
    Write-Host ("Accepted {0}/{1} in {2:N2}s. Report: {3}" -f $accepted, $Count, $stopwatch.Elapsed.TotalSeconds, $csv)
    if ($accepted -ne $Count -or $curlExitCode -ne 0) {
        throw 'Some submissions could not be confirmed. Check the CSV before submitting more notifications.'
    }
}
finally {
    Remove-Item -LiteralPath $temp -Recurse -Force
}
