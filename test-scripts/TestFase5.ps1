$tokenUrl = 'http://localhost:8082/realms/notifications/protocol/openid-connect/token'

function Get-ClientToken {
    param([string]$ClientId)

    $secret = Read-Host "Client secret de $ClientId"
    $response = Invoke-RestMethod -Method Post -Uri $tokenUrl `
        -ContentType 'application/x-www-form-urlencoded' `
        -Body @{
        grant_type    = 'client_credentials'
        client_id     = $ClientId
        client_secret = $secret
    } -ErrorAction Stop

    return $response.access_token
}

$tokenA = Get-ClientToken 'CLIENT_A'
$tokenB = Get-ClientToken 'CLIENT_B'

$api = 'http://localhost:8080/api/v1/notifications'
$idA = 28
$idB = 29

curl.exe -i "$api/$idB"                                             # No authentication
curl.exe -i "$api/$idB" -H "Authorization: Bearer token-invalido"   # Wrong secret
curl.exe -i "$api/$idA" -H "Authorization: Bearer $tokenA"          # 403
curl.exe -i "$api/$idB" -H "Authorization: Bearer $tokenB"          # 200
curl.exe -i "$api/$idA" -H "Authorization: Bearer $tokenB"          # 404