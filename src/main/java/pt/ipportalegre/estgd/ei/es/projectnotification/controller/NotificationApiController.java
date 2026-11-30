package pt.ipportalegre.estgd.ei.es.projectnotification.controller;

import jakarta.persistence.EntityNotFoundException;
import jakarta.validation.Validator;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import pt.ipportalegre.estgd.ei.es.projectnotification.dto.NotificationRequest;
import pt.ipportalegre.estgd.ei.es.projectnotification.entity.Notification;
import pt.ipportalegre.estgd.ei.es.projectnotification.entity.NotificationChannel;
import pt.ipportalegre.estgd.ei.es.projectnotification.entity.NotificationPriority;
import pt.ipportalegre.estgd.ei.es.projectnotification.entity.NotificationStatus;
import pt.ipportalegre.estgd.ei.es.projectnotification.service.NotificationUseCases;

import java.net.URI;
import java.util.List;

@RestController
@RequestMapping("/api/v1/notifications")
public class NotificationApiController {

    private final NotificationUseCases notifications;
    private final Validator validator;
    private final String clientAKey;
    private final String clientBKey;

    public NotificationApiController(
            NotificationUseCases notifications,
            Validator validator,
            @Value("${app.integration.clients.client-a.key:}") String clientAKey,
            @Value("${app.integration.clients.client-b.key:}") String clientBKey) {
        if (!clientAKey.isBlank() && clientAKey.equals(clientBKey)) {
            throw new IllegalArgumentException("Client API keys must be distinct");
        }

        this.notifications = notifications;
        this.validator = validator;
        this.clientAKey = clientAKey;
        this.clientBKey = clientBKey;
    }

    @PostMapping
    public ResponseEntity<?> create(
            @RequestHeader(name = "X-Api-Key", required = false) String key,
            @RequestBody CreateNotificationRequest body) {
        String source = identifyClient(key);

        NotificationRequest request = new NotificationRequest();
        request.setSubject(body.subject());
        request.setMessage(body.message());
        request.setRecipients(body.recipients() == null ? List.of() : body.recipients());
        request.setChannel(body.channel());
        request.setPriority(body.priority() == null
                ? NotificationPriority.NORMAL
                : body.priority());

        var violations = validator.validate(request);
        if (!violations.isEmpty()) {
            ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                    HttpStatus.BAD_REQUEST, "The notification request is invalid.");

            problem.setProperty("errors", violations.stream()
                    .map(violation -> new ValidationError(
                            violation.getPropertyPath().toString(),
                            violation.getMessage()))
                    .toList());

            return ResponseEntity.badRequest().body(problem);
        }

        Long id = notifications.createNotification(request, source);

        return ResponseEntity.accepted()
                .location(URI.create("/api/v1/notifications/" + id))
                .body(new AcceptedNotification(id));
    }

    @GetMapping("/{id}")
    public NotificationResult get(
            @RequestHeader(name = "X-Api-Key", required = false) String key,
            @PathVariable Long id) {
        String source = identifyClient(key);

        Notification notification;
        try {
            notification = notifications.getNotification(id);
        } catch (EntityNotFoundException exception) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }

        if (!source.equals(notification.getSourceApplication())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }

        return new NotificationResult(
                notification.getId(),
                notification.getSourceApplication(),
                notification.getStatus(),
                notification.getAttemptCount());
    }

    private String identifyClient(String key) {
        if (!clientAKey.isBlank() && clientAKey.equals(key)) {
            return "CLIENT_A";
        }

        if (!clientBKey.isBlank() && clientBKey.equals(key)) {
            return "CLIENT_B";
        }

        throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Invalid API key");
    }

    public record CreateNotificationRequest(
            String subject,
            String message,
            List<String> recipients,
            NotificationChannel channel,
            NotificationPriority priority) {}

    public record AcceptedNotification(Long id) {}

    public record NotificationResult(
            Long id,
            String sourceApplication,
            NotificationStatus status,
            int attemptCount) {}

    public record ValidationError(String field, String message) {}
}