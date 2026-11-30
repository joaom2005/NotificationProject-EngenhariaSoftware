package pt.ipportalegre.estgd.ei.es.projectnotification.sender;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import pt.ipportalegre.estgd.ei.es.projectnotification.entity.Notification;
import pt.ipportalegre.estgd.ei.es.projectnotification.entity.NotificationChannel;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;

@Component
public class SmsSender implements NotificationSender {

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    private final String accountSid;
    private final String authToken;
    private final String from;

    public SmsSender(
            @Value("${app.sms.account-sid:}") String accountSid,
            @Value("${app.sms.auth-token:}") String authToken,
            @Value("${app.sms.from:}") String from) {
        this.accountSid = accountSid;
        this.authToken = authToken;
        this.from = from;
    }

    @Override
    public NotificationChannel channel() {
        return NotificationChannel.SMS;
    }

    @Override
    public void send(Notification notification) {
        if (accountSid.isBlank() || authToken.isBlank() || from.isBlank()) {
            throw new PermanentDeliveryException("SMS provider is not configured");
        }

        var recipients = notification.getRecipients();
        if (recipients.size() != 1
                || !recipients.getFirst().matches("\\+[1-9][0-9]{1,14}")) {
            throw new PermanentDeliveryException(
                    "SMS requires one recipient in international format");
        }

        String form = "To=" + encode(recipients.getFirst())
                + "&From=" + encode(from)
                + "&Body=" + encode("sms_appointment_reminders");   // Free trial only supports templates

        String credentials = Base64.getEncoder().encodeToString(
                (accountSid + ":" + authToken).getBytes(StandardCharsets.UTF_8));

        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("https://api.twilio.com/2010-04-01/Accounts/"
                                + accountSid + "/Messages.json"))
                .timeout(Duration.ofSeconds(10))
                .header("Authorization", "Basic " + credentials)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();

        int status;
        try {
            HttpResponse<String> response = httpClient.send(
                    request, HttpResponse.BodyHandlers.ofString());

            status = response.statusCode();
        } catch (IOException exception) {
            throw new RetryableDeliveryException("Could not complete SMS request");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new RetryableDeliveryException("SMS request interrupted");
        }

        if (status >= 200 && status < 300) {
            return;
        }

        if (status == 429 || status >= 500) {
            throw new RetryableDeliveryException("SMS provider returned HTTP " + status);
        }

        throw new PermanentDeliveryException("SMS provider returned HTTP " + status);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}