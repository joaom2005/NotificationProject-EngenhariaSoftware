package pt.ipportalegre.estgd.ei.es.projectnotification;

import jakarta.persistence.EntityNotFoundException;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

import pt.ipportalegre.estgd.ei.es.projectnotification.controller.GlobalExceptionHandler;
import pt.ipportalegre.estgd.ei.es.projectnotification.controller.NotificationApiController;
import pt.ipportalegre.estgd.ei.es.projectnotification.dto.NotificationRequest;
import pt.ipportalegre.estgd.ei.es.projectnotification.entity.Notification;
import pt.ipportalegre.estgd.ei.es.projectnotification.entity.NotificationChannel;
import pt.ipportalegre.estgd.ei.es.projectnotification.entity.NotificationPriority;
import pt.ipportalegre.estgd.ei.es.projectnotification.entity.NotificationStatus;
import pt.ipportalegre.estgd.ei.es.projectnotification.service.NotificationUseCases;

import java.net.URI;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class NotificationApiControllerTest {

    private final NotificationUseCases service = mock(NotificationUseCases.class);
    private ValidatorFactory validatorFactory;
    private NotificationApiController controller;

    @BeforeEach
    void setUp() {
        validatorFactory = Validation.buildDefaultValidatorFactory();
        controller = new NotificationApiController(
                service, validatorFactory.getValidator());
        authenticateAs("CLIENT_B");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        validatorFactory.close();
    }

    @Test
    void acceptsWebhookAndRecordsClientBAsOrigin() {
        when(service.createNotification(any(NotificationRequest.class), eq("CLIENT_B")))
                .thenReturn(42L);

        var response = controller.create(webhookRequest("Lembrete"));

        assertEquals(HttpStatus.ACCEPTED, response.getStatusCode());
        assertEquals(URI.create("/api/v1/notifications/42"), response.getHeaders().getLocation());
        assertEquals(new NotificationApiController.AcceptedNotification(42L), response.getBody());

        var request = ArgumentCaptor.forClass(NotificationRequest.class);
        verify(service).createNotification(request.capture(), eq("CLIENT_B"));
        assertEquals(NotificationChannel.WEBHOOK, request.getValue().getChannel());
        assertEquals(NotificationPriority.NORMAL, request.getValue().getPriority());
        assertTrue(request.getValue().getRecipients().isEmpty());
    }

    @Test
    void rejectsBlankSubjectWithoutSubmitting() {
        var response = controller.create(webhookRequest(" "));

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        verifyNoInteractions(service);
    }

    @Test
    void rejectsTokenWithoutClientIdBeforeLookingUpNotification() {
        authenticateWithoutClientId();

        var error = assertThrows(ResponseStatusException.class,
                () -> controller.get(42L));

        assertEquals(HttpStatus.FORBIDDEN, error.getStatusCode());
        verifyNoInteractions(service);
    }

    @Test
    void returnsStatusForTheApplicationThatSubmittedTheNotification() {
        Notification notification = sentNotification();
        when(service.getNotification(42L)).thenReturn(notification);

        var result = controller.get(42L);

        assertEquals(42L, result.id());
        assertEquals("CLIENT_B", result.sourceApplication());
        assertEquals(NotificationStatus.SENT, result.status());
        assertEquals(1, result.attemptCount());
        assertTrue(result.attempts().isEmpty());
    }

    @Test
    void exposesTheAttemptHistoryOfTheNotification() {
        Notification notification = new Notification(
                java.util.List.of(), "Subject", "Body", NotificationChannel.WEBHOOK);
        notification.setSourceApplication("CLIENT_B");
        notification.recordAttempt(false, "SimulatedDeliveryException: boom",
                java.time.LocalDateTime.parse("2026-12-12T10:00:00"));
        notification.recordAttempt(true, null,
                java.time.LocalDateTime.parse("2026-12-12T10:01:00"));
        when(service.getNotification(42L)).thenReturn(notification);

        var attempts = controller.get(42L).attempts();

        assertEquals(2, attempts.size());
        assertEquals(1, attempts.get(0).attemptNumber());
        assertEquals(false, attempts.get(0).success());
        assertEquals("SimulatedDeliveryException: boom", attempts.get(0).errorMessage());
        assertEquals(true, attempts.get(1).success());
    }

    @Test
    void hidesNotificationsFromOtherApplicationsWithHttp404() throws Exception {
        authenticateAs("CLIENT_C");
        Notification notification = sentNotification();
        when(service.getNotification(42L)).thenReturn(notification);

        var mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(get("/api/v1/notifications/{id}", 42L))
                .andExpect(status().isNotFound());
    }

    @Test
    void returnsNotFoundForAnUnknownId() {
        when(service.getNotification(42L)).thenThrow(new EntityNotFoundException());

        var error = assertThrows(ResponseStatusException.class,
                () -> controller.get(42L));

        assertEquals(HttpStatus.NOT_FOUND, error.getStatusCode());
    }

    private void authenticateAs(String clientId) {
        Jwt jwt = Jwt.withTokenValue("test-token")
                .header("alg", "RS256")
                .claim("sub", clientId)
                .claim("azp", clientId)
                .build();
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new JwtAuthenticationToken(jwt));
        SecurityContextHolder.setContext(context);
    }

    private void authenticateWithoutClientId() {
        Jwt jwt = Jwt.withTokenValue("test-token")
                .header("alg", "RS256")
                .claim("sub", "someone")
                .build();
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new JwtAuthenticationToken(jwt));
        SecurityContextHolder.setContext(context);
    }

    private NotificationApiController.CreateNotificationRequest webhookRequest(String subject) {
        return new NotificationApiController.CreateNotificationRequest(
                subject, "Consulta amanhã.", null, NotificationChannel.WEBHOOK, null);
    }

    private Notification sentNotification() {
        Notification notification = mock(Notification.class);
        when(notification.getId()).thenReturn(42L);
        when(notification.getSourceApplication()).thenReturn("CLIENT_B");
        when(notification.getStatus()).thenReturn(NotificationStatus.SENT);
        when(notification.getAttemptCount()).thenReturn(1);
        return notification;
    }
}