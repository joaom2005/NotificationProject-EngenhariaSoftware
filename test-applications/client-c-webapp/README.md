# ClientC · Notificações REST

Cliente web de demonstração. Submete notificações CONSOLE e consulta o estado através da API REST. A aplicação corre localmente em http://127.0.0.1:8083.

## Arranque

1. No realm `notifications` do Keycloak, cria o cliente confidencial `CLIENT_C` e ativa a conta de serviço. Atribui os client scopes `notifications.create`, `notifications.read` e `notifications-api` como Default. O token deve incluir a audiência `notification-service`.
2. Adiciona `CLIENT_C` à lista de identidades reconhecidas pelo `currentClient()` do Serviço de Notificações. Arranca o serviço e o Keycloak.
3. Na raiz deste projeto, usa PowerShell e o JDK configurado no `pom.xml`.

```powershell
$env:NOTIFICATION_CLIENT_C_SECRET = Read-Host "Client secret de CLIENT_C"
.\mvnw.cmd spring-boot:run
```

O navegador comunica com o ClientC. O ClientC obtém o token do Keycloak e chama a API no servidor. Os endereços podem ser definidos com `NOTIFICATION_API_URL` e `NOTIFICATION_TOKEN_URL`. Por defeito, usa o serviço na porta 8080 e o Keycloak na porta 8082.

Submete uma notificação e abre a ligação com o ID devolvido. Se estiver em PENDING, volta a consultar depois de o worker processar o pedido.
