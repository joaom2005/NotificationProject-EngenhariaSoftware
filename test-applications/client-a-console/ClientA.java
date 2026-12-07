import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.regex.Pattern;

public class ClientA {

    private static final String API_URL =
            "http://localhost:8080/api/v1/notifications";

    private static final URI TOKEN_URL = URI.create(
            "http://localhost:8082/realms/notifications/protocol/openid-connect/token");

    public static void main(String[] args) {
        if (args.length == 0) {
            printUsage();
            return;
        }

        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();

        try {
            HttpRequest.Builder request = switch (args[0]) {
                case "send" -> buildSendRequest(args);
                case "status" -> buildStatusRequest(args);
                default -> throw new IllegalArgumentException("Comando desconhecido.");
            };
            HttpResponse<String> response = client.send(
                    request.header("Authorization", "Bearer " + requestToken(client)).build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

            System.out.println("HTTP " + response.statusCode());
            response.headers().firstValue("Location")
                    .ifPresent(location -> System.out.println("Location: " + location));
            System.out.println(response.body());
        } catch (IllegalArgumentException exception) {
            System.err.println(exception.getMessage());
            printUsage();
        } catch (IOException exception) {
            System.err.println("Erro no pedido HTTP: " + exception.getMessage());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            System.err.println("Pedido interrompido.");
        }
    }

    private static HttpRequest.Builder buildSendRequest(String[] args) {
        if (args.length > 2) {
            throw new IllegalArgumentException("O comando send aceita uma prioridade.");
        }

        String priority = args.length == 2
                ? args[1].toUpperCase(Locale.ROOT)
                : "NORMAL";

        if (!priority.equals("HIGH") && !priority.equals("NORMAL") && !priority.equals("LOW")) {
            throw new IllegalArgumentException("A prioridade deve ser HIGH, NORMAL ou LOW.");
        }

        String json = """
                {
                  "subject": "Teste da aplicação A",
                  "message": "Notificação enviada pelo cliente de consola.",
                  "channel": "CONSOLE",
                  "priority": "%s"
                }
                """.formatted(priority);

        return requestTo(API_URL)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
    }

    private static HttpRequest.Builder buildStatusRequest(String[] args) {
        if (args.length != 2 || !args[1].matches("[1-9][0-9]*")) {
            throw new IllegalArgumentException("O comando status precisa de um ID positivo.");
        }

        return requestTo(API_URL + "/" + args[1])
                .GET();
    }

    private static HttpRequest.Builder requestTo(String url) {
        return HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(10));
    }

    private static void printUsage() {
        System.out.println("Comandos: send [HIGH|NORMAL|LOW] ou status <id>");
    }

    private static String requestToken(HttpClient client) throws IOException, InterruptedException {
        String secret = System.getenv("NOTIFICATION_CLIENT_A_SECRET");
        if (secret == null || secret.isBlank()) {
            throw new IllegalArgumentException("Define NOTIFICATION_CLIENT_A_SECRET.");
        }

        String form = "grant_type=client_credentials&client_id=CLIENT_A&client_secret="
                + URLEncoder.encode(secret, StandardCharsets.UTF_8);
        HttpRequest request = HttpRequest.newBuilder(TOKEN_URL)
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();

        HttpResponse<String> response = client.send(request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() != 200) {
            throw new IOException("O Keycloak devolveu HTTP " + response.statusCode());
        }

        // Keycloak returns a signed JWT, whose characters need no JSON escaping.
        var token = Pattern.compile(
                        "\"access_token\"\\s*:\\s*\"([A-Za-z0-9_-]+(?:\\.[A-Za-z0-9_-]+){2})\"")
                .matcher(response.body());
        if (!token.find()) {
            throw new IOException("A resposta do Keycloak não contém um JWT de acesso.");
        }
        return token.group(1);
    }
}
