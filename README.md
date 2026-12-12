# Serviço de Notificações

Projeto de Engenharia de Software. O serviço aceita pedidos pela interface web interna ou pela API REST, guarda-os em MySQL e processa-os em segundo plano. O ClientC é uma aplicação web independente que utiliza a API. Os clientes de consola A e B demonstram as permissões e a entrega por webhook.

A entrega é assíncrona: o pedido fica guardado como `PENDING` e é processado em segundo plano, com tentativas registadas e novas tentativas em caso de falha temporária. O funcionamento está descrito na secção 5.

## Pré-requisitos

- IntelliJ IDEA com JDK 27 configurado. Os dois projetos Maven usam essa versão no `pom.xml`.
- MySQL disponível em `localhost:3307`. A configuração aponta para a base `notificationDB` e permite criá-la no arranque, desde que a conta tenha permissões.
- Docker Desktop para arrancar o Keycloak local e PowerShell para executar os scripts de demonstração.

| Componente | Endereço local |
|---|---|
| Serviço de Notificações | [http://localhost:8080](http://localhost:8080) |
| Keycloak | [http://localhost:8082/admin/master/console/](http://localhost:8082/admin/master/console/) |
| Recetor de webhook do ClientB | `http://localhost:8081/webhooks/notifications` |
| Aplicação web ClientC | [http://127.0.0.1:8083](http://127.0.0.1:8083) |

## 1. Configurar MySQL e Keycloak

Arranca o MySQL e copia o `.env.example` da raiz para `.env`. Preenche `DB_USERNAME` e `DB_PASSWORD`. Se quiseres demonstrar EMAIL ou SMS, preenche também os valores de email ou Twilio do exemplo. Para uma demonstração só com CONSOLE e WEBHOOK, configura `app.delivery.bounce.enabled=false` no `application.properties` do serviço se não estiveres a usar uma caixa de correio. Mantém `app.delivery.simulate.enabled=off` para observar a entrega real do webhook.

No primeiro arranque do Keycloak, executa `RunKeyclocker.ps1` no terminal PowerShell do IntelliJ e define a palavra-passe de administração solicitada. Nos arranques seguintes, inicia o contentor `notifications-keycloak` na lista **Containers** do Docker Desktop. Abre a consola e entra como `admin`.

No realm `notifications`, cria os três clientes OpenID Connect com **Client authentication** e **Service accounts roles** ativos. Obtém o segredo de cada um no separador **Credentials**. O fluxo usado é `client_credentials`.

1. Em **Client scopes**, cria `notifications.create` e `notifications.read` com **Include in token scope** ativo.
2. Cria o scope `notifications-api`. Em **Mappers**, adiciona um mapper do tipo **Audience** com **Included Custom Audience** igual a `notification-service` e **Add to access token** ativo.
3. No separador **Client scopes** de cada cliente, adiciona os scopes abaixo como **Default**.

| Cliente | Scopes |
|---|---|
| `CLIENT_A` | `notifications.create`, `notifications-api` |
| `CLIENT_B` | `notifications.create`, `notifications.read`, `notifications-api` |
| `CLIENT_C` | `notifications.create`, `notifications.read`, `notifications-api` |

## 2. Arrancar o serviço no IntelliJ

1. Abre a pasta raiz do projeto com **File → Open** e carrega o `pom.xml` como projeto Maven.
2. Em **Project Structure → Project**, seleciona o JDK 27. Se o Maven usar outro JDK, ajusta também o **JRE** nas definições do Maven Runner.
3. Abre `ProjectNotificationApplication.java` e carrega no triângulo verde junto ao método `main`. Em **Run → Edit Configurations**, confirma que o **Working directory** é a pasta raiz que contém o `.env` do serviço.
4. Abre [http://localhost:8080](http://localhost:8080) para aceder à interface original.

## 3. Arrancar o ClientC no IntelliJ

1. Abre `test-applications/client-c-webapp` **numa nova janela do IntelliJ** como projeto Maven e seleciona o JDK 27.
2. Copia o `.env.example` dessa pasta para `.env` e preenche `NOTIFICATION_CLIENT_C_SECRET` com o segredo do `CLIENT_C`.
3. Abre `ClientCApplication.java` e executa o método `main` pelo triângulo verde. Confirma que o **Working directory** é a pasta `client-c-webapp`, porque é de lá que o Spring lê o `.env`.
4. Abre [http://127.0.0.1:8083](http://127.0.0.1:8083), cria uma notificação e consulta o **ID devolvido nessa submissão**. A origem deve ser `CLIENT_C`. Repete a consulta se o pedido ainda estiver `PENDING`. O resultado inclui o número de tentativas e o histórico de cada uma (data, sucesso e erro).

## 4. Testar e demonstrar

- **Testes automatizados.** Na janela do serviço, abre **View → Tool Windows → Maven**. Em **Lifecycle**, executa `clean` e depois `test`. O teste de integração de prioridades usa `notificationPriorityTestDB` em MySQL na porta `3307`. Os cenários de entrega estão em `DeliveryProcessorTest`: envio com sucesso, falha seguida de sucesso, várias falhas, máximo de tentativas, nova tentativa só depois da data marcada, falha definitiva, segundo worker que não envia enquanto a reserva está ativa e worker que morre a meio.
- **Simulação de falhas.** Em `application.properties`, define `app.delivery.simulate.enabled=true`. Cada notificação falha `app.delivery.simulate.failures-per-notification` vezes (por defeito 2) e depois é entregue. Um valor negativo faz falhar sempre, o que leva a notificação a `FAILED` ao fim de `app.delivery.max-attempts` tentativas. O histórico de tentativas aparece na página de detalhes da notificação. Volta a pôr `off` no fim.
- **Cliente A.** Executa `send-test-a.ps1` no terminal PowerShell do IntelliJ, a partir da raiz. A criação deve ser aceite com `202`. A consulta com a identidade A deve devolver `403`.
- **Cliente B.** Executa `send-test-b.ps1` no terminal PowerShell do IntelliJ, a partir da raiz. Mantém o recetor à escuta em `8081`. O ID deve coincidir no pedido aceite, no JSON recebido pelo webhook e na consulta final com estado `SENT`.
- **API e segurança.** O `testTokens.ps1` obtém um token do B, cria uma notificação e consulta-a. No ensaio de segurança, inclui também um pedido sem token e outro com token inválido (`401`), a consulta pelo A (`403`), a consulta pelo B de um ID próprio (`200`) e a consulta de um ID de A pelo B (`404`). Usa os IDs obtidos nessa execução.
- **Indisponibilidade do Keycloak.** Depois de uma consulta bem-sucedida, para o Keycloak e repete o pedido com o mesmo token ainda válido. A API pode continuar a aceitá-lo enquanto a chave pública estiver em cache. Volta a arrancar o Keycloak no fim do ensaio.

Os scripts que chamam a API precisam dos segredos dos respetivos clientes. Usa valores locais durante a execução e deixa os ficheiros `.env`, os segredos e os tokens fora da entrega.

## 5. Processamento das notificações

### Percurso de uma notificação

1. **Entrada.** A interface web ou a API guarda a notificação como `PENDING` e responde logo. O utilizador não espera pelo envio.
2. **Disparo.** O `DeliveryScheduler` regista `app.delivery.workers` tarefas, cada uma a correr com intervalo de `app.delivery.poll-interval-ms`. Cada tarefa chama o `DeliveryProcessor`.
3. **Reserva.** O `NotificationClaimer` escolhe a próxima notificação devida por prioridade (uma notificação sobe de nível ao fim de `priority.normal-after` e `priority.high-after`, para nunca ficar esquecida). Numa transação curta, lê a linha com um lock pessimista (`findLockedById`) e `tryClaim()` põe `nextAttemptAt` em `agora + claim-duration`. Se outro worker a reservou primeiro, `tryClaim()` devolve falso e a leitura da fila repete-se.
4. **Envio.** O `DeliveryProcessor` pede ao `NotificationSenderRegistry` o sender do canal (EMAIL, SMS, CONSOLE ou WEBHOOK) e envia **fora de qualquer transação**, por isso um envio lento não segura a base de dados.
5. **Resultado.** Numa segunda transação curta, o `recordOutcome` regista a tentativa (`DeliveryAttempt`) e decide o estado:
    - envio aceite: `SENT`;
    - falha definitiva ou tentativas esgotadas (`max-attempts`): `FAILED`;
    - falha temporária com tentativas disponíveis: continua `PENDING`, com `nextAttemptAt` em `agora + n x retry-delay` (espera linear, calculada pela `RetryPolicy`).
6. **Rejeição tardia.** Se `app.delivery.bounce.enabled=true`, o `BounceScheduler` procura por IMAP emails de rejeição das notificações de email enviadas dentro da janela `bounce.window` (24 horas por defeito) e passa-as de `SENT` a `BOUNCED`.

Estados: `PENDING` → `SENT` → (`BOUNCED`), ou `PENDING` → `FAILED`. A notificação nunca é apagada.

### Decisões arquiteturais

| Questão | Decisão |
|---|---|
| Onde está o estado | Na base de dados (MySQL). Nenhum componente guarda estado em memória, por isso um reinício não perde nada. |
| Como é desencadeado o processamento | O `DeliveryScheduler` acorda periodicamente os workers. Pedir o envio e entregar deixam de ser a mesma operação. |
| Como são tratadas as falhas | O sender lança `RetryableDeliveryException` (temporária) ou `PermanentDeliveryException` (definitiva). Qualquer outro erro conta como definitivo. |
| Como são feitas as novas tentativas | A notificação continua `PENDING` com uma nova data em `nextAttemptAt`. O mesmo mecanismo do scheduler volta a apanhá-la. |
| Como se garante que não desaparece | Só é alterada em transações curtas, e o envio acontece sem alterar o estado. Se a aplicação morrer a meio, a reserva expira sozinha ao fim de `claim-duration` e a notificação volta a ser processada. |
| Conflitos entre workers | O lock pessimista na linha serializa a reserva. `nextAttemptAt` no futuro mantém a reserva durante o envio. |
| Separação de responsabilidades | `DeliveryScheduler` (quando), `NotificationClaimer` (qual e quem), `NotificationSenderRegistry` e senders (como), `RetryPolicy` (se e quando repetir), `Notification` (estado e histórico). Um canal novo é uma classe nova, sem alterar o processamento. |

### Garantias e limitações

- **Pelo menos uma vez.** Uma notificação nunca se perde, mas pode ser enviada duas vezes se a aplicação morrer entre o envio e a gravação do resultado. Para o email, `app.delivery.verify.enabled=true` procura o `Message-ID` da notificação na pasta de enviados antes de reenviar.
- **Reserva e timeouts.** A reserva (`claim-duration`, 5 minutos) é muito maior que a duração máxima de um envio, que os timeouts de cada canal limitam: SMTP com 5 s para ligar e 10 s por leitura e por escrita, webhook com 3 s e 5 s, SMS com 5 s e 10 s. Se um envio ficasse parado mais do que a reserva, outro worker poderia reservar a mesma notificação e o resultado do primeiro ainda seria gravado se a notificação continuasse `PENDING`. Só uma pausa da JVM ou da máquina o provoca, e o pior caso é um envio duplicado ou uma tentativa mal registada. A solução, se for necessária, é comparar no `recordOutcome` o `nextAttemptAt` e o `attemptCount` lidos antes do envio.
- **Muitos workers.** `spring.task.scheduling.pool.size` (3) tem de ser pelo menos `app.delivery.workers` mais um, por causa do `BounceScheduler`. Se aumentares os workers, aumenta também o pool.
- **Se o volume crescer.** O processamento por consulta periódica pode passar a `SELECT ... FOR UPDATE SKIP LOCKED`, que escolhe e bloqueia numa só consulta, ou a uma fila de mensagens, sem alterar os senders nem a `RetryPolicy`.

### Configuração

| Propriedade | Por defeito | Efeito |
|---|---|---|
| `app.delivery.workers` | 2 | Número de workers em simultâneo |
| `app.delivery.poll-interval-ms` | 5000 | Intervalo entre consultas de cada worker |
| `app.delivery.claim-duration` | 5m | Duração da reserva de uma notificação |
| `app.delivery.max-attempts` | 5 | Tentativas antes de `FAILED` |
| `app.delivery.retry-delay` | 30s | Espera após a 1.ª falha (depois da n-ésima, `n x retry-delay`) |
| `app.delivery.priority.normal-after` / `high-after` | 5m / 10m | Quando uma notificação sobe de prioridade |
| `app.delivery.simulate.enabled` | off | Simula falhas nos senders |
| `app.delivery.verify.enabled` | false | Evita duplicados de email (procura o `Message-ID` por IMAP) |
| `app.delivery.bounce.enabled` | true | Deteta rejeições por IMAP |

## Documentação

Consulta os diagramas de componentes e de classes e os documentos de alterações arquiteturais entregues com o projeto. O contrato de integração da Fase 4 descreve a API dessa versão. Na Fase 5, os pedidos à API usam `Authorization: Bearer <token>`.