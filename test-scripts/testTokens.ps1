$secret = Read-Host "Client secret de CLIENT_B"
$token = (Invoke-RestMethod `
  -Method Post `
  -Uri "http://localhost:8082/realms/notifications/protocol/openid-connect/token" `
  -ContentType "application/x-www-form-urlencoded" `
  -Body @{
    grant_type    = "client_credentials"
    client_id     = "CLIENT_B"
    client_secret = $secret
}).access_token

$api = "http://localhost:8080/api/v1/notifications"
$headers = @{ Authorization = "Bearer $token" }

$created = Invoke-RestMethod -Method Post -Uri $api -Headers $headers `
  -ContentType "application/json" `
  -Body '{"subject":"Teste Fase 5","message":"Pedido autenticado","channel":"CONSOLE"}'

Invoke-RestMethod -Uri "$api/$($created.id)" -Headers $headers