package pt.ipportalegre.estgd.ei.es.projectnotification.controller;

import jakarta.persistence.EntityNotFoundException;
import jakarta.validation.Validator;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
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
import java.time.LocalDateTime;
import java.util.List;

@RestController
@RequestMapping("/api/v1/notifications")
public class NotificationApiController {

    private final NotificationUseCases notifications;
    private final Validator validator;

    public record CreateNotificationRequest(
            String subject,
            String message,
            List<String> recipients,
            NotificationChannel channel,
            NotificationPriority priority) {}

    public record AcceptedNotification(Long id) {}

    /** One delivery attempt, so a client can see how the processing went. */
    public record AttemptResult(
            int attemptNumber,
            LocalDateTime attemptedAt,
            boolean success,
            String errorMessage) {}

    public record NotificationResult(
            Long id,
            String sourceApplication,
            NotificationStatus status,
            int attemptCount,
            List<AttemptResult> attempts) {}

    public record ValidationError(String field, String message) {}


    public NotificationApiController(
            NotificationUseCases notifications,
            Validator validator) {
        this.notifications = notifications;
        this.validator = validator;
    }

    @PostMapping
    public ResponseEntity<?> create(
            @RequestBody CreateNotificationRequest body) {
        String source = currentClient();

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
            @PathVariable Long id) {
        String source = currentClient();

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
                notification.getAttemptCount(),
                notification.getAttempts().stream()
                        .map(attempt -> new AttemptResult(
                                attempt.getAttemptNumber(),
                                attempt.getAttemptedAt(),
                                attempt.isSuccess(),
                                attempt.getErrorMessage()))
                        .toList());
    }

    private String currentClient() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();

        // The identity provider decides which applications exist and what they may do (scopes).
        // The service only needs to know which application the request came from.
        if (authentication instanceof JwtAuthenticationToken jwtAuthentication) {
            String clientId = jwtAuthentication.getToken().getClaimAsString("azp");

            if (clientId != null && !clientId.isBlank()) {
                return clientId;
            }
        }

        throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Token does not identify a client application");
    }
}