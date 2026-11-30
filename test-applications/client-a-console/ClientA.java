import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;

public class ClientA {

    private static final String API_URL =
            "http://localhost:8080/api/v1/notifications";

    public static void main(String[] args) {
        if (args.length == 0) {
            printUsage();
            return;
        }

        String apiKey = System.getenv("NOTIFICATION_CLIENT_A_KEY");
        if (apiKey == null || apiKey.isBlank()) {
            System.err.println("Define a variável NOTIFICATION_CLIENT_A_KEY.");
            return;
        }

        HttpRequest request;
        try {
            request = switch (args[0]) {
                case "send" -> buildSendRequest(args, apiKey);
                case "status" -> buildStatusRequest(args, apiKey);
                default -> throw new IllegalArgumentException("Comando desconhecido.");
            };
        } catch (IllegalArgumentException exception) {
            System.err.println(exception.getMessage());
            printUsage();
            return;
        }

        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();

        try {
            HttpResponse<String> response = client.send(
                    request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

            System.out.println("HTTP " + response.statusCode());
            response.headers().firstValue("Location")
                    .ifPresent(location -> System.out.println("Location: " + location));
            System.out.println(response.body());
        } catch (IOException exception) {
            System.err.println("Erro no pedido HTTP: " + exception.getMessage());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            System.err.println("Pedido interrompido.");
        }
    }

    private static HttpRequest buildSendRequest(String[] args, String apiKey) {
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

        return requestTo(API_URL, apiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                .build();
    }

    private static HttpRequest buildStatusRequest(String[] args, String apiKey) {
        if (args.length != 2 || !args[1].matches("[1-9][0-9]*")) {
            throw new IllegalArgumentException("O comando status precisa de um ID positivo.");
        }

        return requestTo(API_URL + "/" + args[1], apiKey)
                .GET()
                .build();
    }

    private static HttpRequest.Builder requestTo(String url, String apiKey) {
        return HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(10))
                .header("X-Api-Key", apiKey);
    }

    private static void printUsage() {
        System.out.println("Comandos: send [HIGH|NORMAL|LOW] ou status <id>");
    }
}