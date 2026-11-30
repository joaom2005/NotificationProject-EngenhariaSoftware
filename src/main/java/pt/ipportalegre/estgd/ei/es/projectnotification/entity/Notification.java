package pt.ipportalegre.estgd.ei.es.projectnotification.entity;

import jakarta.persistence.*;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

@Entity
@Table(name = "notifications", indexes = {
        @Index(name = "idx_notifications_status_next_attempt",
                columnList = "status, next_attempt_at")
})
public class Notification {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(
            name = "notification_recipient_addresses",
            joinColumns = @JoinColumn(name = "notification_id")
    )
    @Column(name = "address", nullable = false)
    private List<String> recipients = new ArrayList<>();

    @Column(nullable = false)
    private String subject;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String message;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    @Column(length = 36)
    private String claimToken;

    private LocalDateTime claimUntil;

    @Column(nullable = false, length = 100,
            columnDefinition = "varchar(100) default 'WEB'")
    private String sourceApplication = "WEB";

    // Delivery tracking

    // The column default only matters for rows created before delivery tracking existed:
    // they were sent synchronously, so SENT is correct and the scheduler will not resend them.
    // New notifications always get an explicit PENDING from this field initializer.
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, columnDefinition = "varchar(20) default 'SENT'")
    private NotificationStatus status = NotificationStatus.PENDING;

    /** Number of delivery attempts made so far (successful or not). */
    @Column(nullable = false)
    private int attemptCount = 0;

    /** Earliest moment the next attempt may run. Null means "as soon as possible". */
    @Column(name = "next_attempt_at")
    private LocalDateTime nextAttemptAt;

    /** Moment the mail server accepted the notification. Null for rows created before bounce tracking. */
    private LocalDateTime sentAt;

    /** Why the notification bounced. Null unless the status is BOUNCED. */
    @Column(columnDefinition = "TEXT")
    private String bounceReason;

    // LAZY on purpose: 'recipients' is already an EAGER List, and fetching two
    // eager Lists at once makes Hibernate throw MultipleBagFetchException.
    @OneToMany(mappedBy = "notification", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("attemptNumber ASC")
    private List<DeliveryAttempt> attempts = new ArrayList<>();

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, columnDefinition = "varchar(20) default 'EMAIL'")
    private NotificationChannel channel = NotificationChannel.EMAIL;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, columnDefinition = "varchar(20) default 'NORMAL'")
    private NotificationPriority priority = NotificationPriority.NORMAL;

    // Constructors

    public Notification() {
        this.createdAt = LocalDateTime.now();
    }

    public Notification(List<String> recipients, String subject, String message,
                        NotificationChannel channel) {
        this(recipients, subject, message, channel, NotificationPriority.NORMAL);
    }

    public Notification(List<String> recipients, String subject, String message,
                        NotificationChannel channel, NotificationPriority priority) {
        this.recipients = new ArrayList<>(recipients);
        this.subject = subject;
        this.message = message;
        this.channel = Objects.requireNonNull(channel, "channel must not be null");
        this.priority = Objects.requireNonNull(priority, "priority must not be null");
        this.createdAt = LocalDateTime.now();
    }

    // Delivery behaviour

    /**
     * Records one delivery attempt: appends it to the history and bumps the counter.
     * Does NOT change the status; deciding between PENDING, SENT and FAILED
     * is the job of the delivery component, which knows the retry policy.
     */
    public DeliveryAttempt recordAttempt(boolean success, String errorMessage, LocalDateTime attemptedAt) {
        attemptCount++;
        DeliveryAttempt attempt = new DeliveryAttempt(this, attemptCount, success, errorMessage, attemptedAt);
        attempts.add(attempt);
        return attempt;
    }

    public void markSent(LocalDateTime sentAt) {
        requirePending();
        this.status = NotificationStatus.SENT;
        this.sentAt = Objects.requireNonNull(sentAt, "sentAt must not be null");
        this.nextAttemptAt = null;
    }

    /** SENT -> BOUNCED. Terminal: the recipient's side rejected the message after we sent it. */
    public void markBounced(String reason) {
        requireSent();
        this.status = NotificationStatus.BOUNCED;
        this.bounceReason = reason;
    }

    private void requireSent() {
        if (status != NotificationStatus.SENT) {
            throw new IllegalStateException(
                    "Notification " + id + " is " + status + " and cannot be marked as bounced");
        }
    }
    /** PENDING -> FAILED. Terminal: no more attempts will be made. */
    public void markFailed() {
        requirePending();
        this.status = NotificationStatus.FAILED;
        this.nextAttemptAt = null;
    }

    /** PENDING -> PENDING, but not eligible for processing until the given moment. */
    public void scheduleRetry(LocalDateTime nextAttemptAt) {
        requirePending();
        this.nextAttemptAt = Objects.requireNonNull(nextAttemptAt, "nextAttemptAt must not be null");
    }

    private void requirePending() {
        if (status != NotificationStatus.PENDING) {
            throw new IllegalStateException(
                    "Notification " + id + " is " + status + " and can no longer change state");
        }
    }

    public boolean tryClaim(String token, LocalDateTime now, LocalDateTime until) {
        if (status != NotificationStatus.PENDING
                || (nextAttemptAt != null && nextAttemptAt.isAfter(now))
                || (claimUntil != null && claimUntil.isAfter(now))) {
            return false;
        }

        claimToken = token;
        claimUntil = until;
        return true;
    }

    public boolean hasClaim(String token) {
        return token.equals(claimToken);
    }

    public void clearClaim() {
        claimToken = null;
        claimUntil = null;
    }

    // Getters and setters

    public Long getId() {
        return id;
    }

    public List<String> getRecipients() { return recipients; }
    public void setRecipients(List<String> recipients) { this.recipients = recipients; }

    public String getSubject() {
        return subject;
    }
    public void setSubject(String subject) {
        this.subject = subject;
    }

    public String getMessage() {
        return message;
    }
    public void setMessage(String message) {
        this.message = message;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getSentAt() { return sentAt; }
    public String getBounceReason() { return bounceReason; }

    public NotificationStatus getStatus() {
        return status;
    }

    public int getAttemptCount() {
        return attemptCount;
    }

    public LocalDateTime getNextAttemptAt() {
        return nextAttemptAt;
    }

    /** Read-only view of the delivery history, oldest attempt first. */
    public List<DeliveryAttempt> getAttempts() {
        return Collections.unmodifiableList(attempts);
    }

    public NotificationChannel getChannel() {
        return channel;
    }

    public NotificationPriority getPriority() {
        return priority;
    }

    public String getSourceApplication() {
        return sourceApplication;
    }
    public void setSourceApplication(String sourceApplication) {
        this.sourceApplication = Objects.requireNonNull(sourceApplication);
    }
}
