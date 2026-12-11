package pt.ipportalegre.estgd.ei.es.projectnotification.delivery;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import pt.ipportalegre.estgd.ei.es.projectnotification.entity.Notification;
import pt.ipportalegre.estgd.ei.es.projectnotification.entity.NotificationStatus;
import pt.ipportalegre.estgd.ei.es.projectnotification.repository.NotificationRepository;

import pt.ipportalegre.estgd.ei.es.projectnotification.sender.NotificationSenderRegistry;
import pt.ipportalegre.estgd.ei.es.projectnotification.sender.PermanentDeliveryException;
import pt.ipportalegre.estgd.ei.es.projectnotification.sender.RetryableDeliveryException;

import java.time.Clock;
import java.time.LocalDateTime;

/**
 * Delivers PENDING notifications and delegates the retry decision to RetryPolicy.
 *
 * <p>The notification row is the single source of truth: it is written to the database
 * before any delivery is attempted, and every outcome is written back afterward, so a
 * crash or a failing sender can never make a notification disappear.
 *
 * <p>The sender is called OUTSIDE any transaction (a slow SMTP server must not hold a
 * database connection). Reserving the notification and recording the outcome each use
 * a short transaction.
 */
@Component
public class DeliveryProcessor {

    private static final Logger log = LoggerFactory.getLogger(DeliveryProcessor.class);

    private final NotificationRepository repository;
    private final NotificationSenderRegistry senderRegistry;
    private final TransactionTemplate transactionTemplate;
    private final NotificationClaimer notificationClaimer;
    private final Clock clock;
    private final RetryPolicy retryPolicy;

    private static final int MAX_ATTEMPTS_PER_POLL = 10;

    public DeliveryProcessor(
            NotificationRepository repository,
            NotificationSenderRegistry senderRegistry,
            TransactionTemplate transactionTemplate,
            NotificationClaimer notificationClaimer,
            Clock clock,
            RetryPolicy retryPolicy) {
        this.repository = repository;
        this.senderRegistry = senderRegistry;
        this.transactionTemplate = transactionTemplate;
        this.notificationClaimer = notificationClaimer;
        this.clock = clock;
        this.retryPolicy = retryPolicy;
    }

    /**
     * Processes a bounded number of available notifications per poll.
     * A problem with one notification never stops the others.
     */
    public void processDueNotifications() {
        for (int i = 0; i < MAX_ATTEMPTS_PER_POLL; i++) {
            Notification notification = notificationClaimer.claimNext();
            if (notification == null) {
                return;
            }

            try {
                deliver(notification);
            } catch (RuntimeException e) {
                log.error("Could not process notification {}",
                        notification.getId(), e);
            }
        }
    }

    private void deliver(Notification notification) {
        Long id = notification.getId();
        LocalDateTime reservedUntil = notification.getNextAttemptAt();
        int attemptsBeforeSend = notification.getAttemptCount();
        String error = null;
        boolean retryable = false;

        try {
            senderRegistry.forChannel(notification.getChannel()).send(notification);
        } catch (RetryableDeliveryException e) {
            error = e.getClass().getSimpleName() + ": " + e.getMessage();
            retryable = true;
            log.warn("Delivery of notification {} failed: {}", id, error);
        } catch (PermanentDeliveryException e) {
            error = e.getClass().getSimpleName() + ": " + e.getMessage();
            log.warn("Permanent delivery failure for notification {}: {}", id, error);
        } catch (RuntimeException e) {
            error = e.getClass().getSimpleName() + ": " + e.getMessage();
            log.error("Unexpected error delivering notification {}", id, e);
        }

        String failure = error;
        boolean canRetry = retryable;

        transactionTemplate.executeWithoutResult(
                transaction -> recordOutcome(id, reservedUntil, attemptsBeforeSend, failure, canRetry));
    }

    /**
     * Stores the result of one attempt and decides the next state.
     * Reloads the notification so it is attached to the current transaction.
     *
     * @param error failure description, or null if the attempt succeeded
     */
    private void recordOutcome(Long id, LocalDateTime reservedUntil, int attemptsBeforeSend,
                               String error, boolean retryable) {
        Notification notification = repository.findLockedById(id).orElse(null);

        // A later attempt may already have scheduled a retry for the same timestamp.
        if (notification == null
                || notification.getStatus() != NotificationStatus.PENDING
                || !reservedUntil.equals(notification.getNextAttemptAt())
                || notification.getAttemptCount() != attemptsBeforeSend) {
            log.warn("Delivery claim for notification {} is no longer current", id);
            return;
        }

        LocalDateTime now = LocalDateTime.now(clock);

        boolean success = (error == null);
        notification.recordAttempt(success, error, now);

        if (success) {
            notification.markSent(now);
        } else if (!retryable || !retryPolicy.hasAttemptsLeft(notification.getAttemptCount())) {
            notification.markFailed();
        } else {
            notification.scheduleRetry(retryPolicy.nextAttemptAt(notification.getAttemptCount(), now));
        }

        repository.save(notification);
    }


}
