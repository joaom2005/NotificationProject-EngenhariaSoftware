package pt.ipportalegre.estgd.ei.es.projectnotification.delivery;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import pt.ipportalegre.estgd.ei.es.projectnotification.entity.Notification;
import pt.ipportalegre.estgd.ei.es.projectnotification.repository.NotificationRepository;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;

@Component
public class NotificationClaimer {

    private final NotificationRepository repository;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;
    private final PriorityPolicy policy;
    private final Duration claimDuration;

    public NotificationClaimer(
            NotificationRepository repository,
            TransactionTemplate transactionTemplate,
            Clock clock,
            PriorityPolicy policy,
            @Value("${app.delivery.claim-duration:5m}") String claimDuration) {
        this.repository = repository;
        this.transactionTemplate = transactionTemplate;
        this.clock = clock;
        this.policy = policy;
        this.claimDuration = DurationStyle.detectAndParse(claimDuration);

        if (this.claimDuration.isZero() || this.claimDuration.isNegative()) {
            throw new IllegalArgumentException("Claim duration must be positive");
        }
    }

    public Notification claimNext() {
        // If another worker reserves the candidate first, read the queue again.
        for (int attempt = 0; attempt < 3; attempt++) {
            LocalDateTime now = LocalDateTime.now(clock);

            Long id = repository.findClaimCandidates(
                            now,
                            policy.normalCutoff(now),
                            policy.highCutoff(now),
                            PageRequest.of(0, 1))
                    .stream()
                    .findFirst()
                    .orElse(null);

            if (id == null) {
                return null;
            }

            Notification claimed = transactionTemplate.execute(_ -> {
                Notification notification = repository.findLockedById(id).orElse(null);
                LocalDateTime claimedAt = LocalDateTime.now(clock);

                // The reservation expires on its own, so a crashed worker never blocks a notification.
                LocalDateTime reservedUntil = claimedAt.plus(claimDuration);
                if (notification == null || !notification.tryClaim(claimedAt, reservedUntil)) {
                    return null;
                }

                return notification;
            });

            if (claimed != null) {
                return claimed;
            }
        }

        return null;
    }
}