import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.regex.Pattern;

public class ClientB {

    private static final String API_URL =
            "http://localhost:8080/api/v1/notifications";

    private static final String WEBHOOK_PATH = "/webhooks/notifications";
    private static final int WEBHOOK_PORT = 8081;

    private static final URI TOKEN_URL = URI.create(
            "http://localhost:8082/realms/notifications/protocol/openid-connect/token");

    public static void main(String[] args) {
        try {
            if (args.length == 1 && args[0].equals("listen")) {
                startReceiver();
            } else if (args.length == 1 && args[0].equals("send")) {
                callApi(null);
            } else if (args.length == 2 && args[0].equals("status")
                    && args[1].matches("[1-9][0-9]*")) {
                callApi(args[1]);
            } else {
                System.err.println("Comandos: listen, send ou status <id>");
            }
        } catch (IOException | IllegalArgumentException exception) {
            System.err.println("Erro: " + exception.getMessage());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            System.err.println("Pedido interrompido.");
        }
    }

    private static void startReceiver() throws IOException {
        HttpServer server = HttpServer.create(
                new InetSocketAddress("127.0.0.1", WEBHOOK_PORT), 0);

        server.createContext(WEBHOOK_PATH, ClientB::receiveWebhook);
        server.start();

        System.out.println("ClientB à escuta em http://127.0.0.1:"
                + WEBHOOK_PORT + WEBHOOK_PATH);
        System.out.println("Carrega em Ctrl+C para parar.");
    }

    private static void receiveWebhook(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!WEBHOOK_PATH.equals(exchange.getRequestURI().getPath())) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }

            if (!"POST".equals(exchange.getRequestMethod())) {
                exchange.getResponseHeaders().set("Allow", "POST");
                exchange.sendResponseHeaders(405, -1);
                return;
            }

            String json = new String(
                    exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);

            System.out.println("Notificação recebida por webhook:");
            System.out.println(json);

            exchange.sendResponseHeaders(204, -1);
        }
    }

    private static void callApi(String id) throws IOException, InterruptedException {
        String url = id == null ? API_URL : API_URL + "/" + id;
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(10));

        if (id == null) {
            String json = """
                    {
                      "subject": "Lembrete de consulta",
                      "message": "Tens uma consulta amanhã às 10h.",
                      "channel": "WEBHOOK",
                      "priority": "NORMAL"
                    }
                    """;

            request.header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
        } else {
            request.GET();
        }

        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();

        HttpResponse<String> response = client.send(
                request.header("Authorization", "Bearer " + requestToken(client)).build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

        System.out.println("HTTP " + response.statusCode());
        response.headers().firstValue("Location")
                .ifPresent(location -> System.out.println("Location: " + location));
        System.out.println(response.body());
    }

    private static String requestToken(HttpClient client) throws IOException, InterruptedException {
        String secret = System.getenv("NOTIFICATION_CLIENT_B_SECRET");
        if (secret == null || secret.isBlank()) {
            throw new IllegalArgumentException("Define NOTIFICATION_CLIENT_B_SECRET.");
        }

        String form = "grant_type=client_credentials&client_id=CLIENT_B&client_secret="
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
