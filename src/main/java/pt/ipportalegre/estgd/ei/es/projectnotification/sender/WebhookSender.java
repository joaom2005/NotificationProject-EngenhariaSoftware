package pt.ipportalegre.estgd.ei.es.projectnotification.sender;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import pt.ipportalegre.estgd.ei.es.projectnotification.entity.Notification;
import pt.ipportalegre.estgd.ei.es.projectnotification.entity.NotificationChannel;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;

@Component
public class WebhookSender implements NotificationSender {

    private final URI destination;
    private final RestClient client;

    public WebhookSender(@Value("${app.webhook.url}") URI destination) {
        this.destination = destination;

        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();

        JdkClientHttpRequestFactory requestFactory =
                new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(5));

        this.client = RestClient.builder()
                .requestFactory(requestFactory)
                .build();
    }

    @Override
    public NotificationChannel channel() {
        return NotificationChannel.WEBHOOK;
    }

    @Override
    public void send(Notification notification) {
        WebhookPayload payload = new WebhookPayload(
                notification.getId(),
                notification.getSubject(),
                notification.getMessage());

        try {
            client.post()
                    .uri(destination)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .onStatus(status -> !status.is2xxSuccessful(), (request, response) -> {
                        int status = response.getStatusCode().value();
                        String error = "Webhook returned HTTP " + status;

                        if (status == 429 || response.getStatusCode().is5xxServerError()) {
                            throw new RetryableDeliveryException(error);
                        }

                        throw new PermanentDeliveryException(error);
                    })
                    .toBodilessEntity();
        } catch (ResourceAccessException exception) {
            throw new RetryableDeliveryException("Could not complete webhook request");
        }
    }

    public record WebhookPayload(Long id, String subject, String message) {}
}