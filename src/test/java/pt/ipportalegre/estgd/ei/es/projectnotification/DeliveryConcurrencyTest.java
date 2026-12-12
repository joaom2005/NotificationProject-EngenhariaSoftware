package pt.ipportalegre.estgd.ei.es.projectnotification;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import pt.ipportalegre.estgd.ei.es.projectnotification.delivery.DeliveryProcessor;
import pt.ipportalegre.estgd.ei.es.projectnotification.delivery.NotificationClaimer;
import pt.ipportalegre.estgd.ei.es.projectnotification.delivery.PriorityPolicy;
import pt.ipportalegre.estgd.ei.es.projectnotification.delivery.RetryPolicy;
import pt.ipportalegre.estgd.ei.es.projectnotification.entity.Notification;
import pt.ipportalegre.estgd.ei.es.projectnotification.entity.NotificationChannel;
import pt.ipportalegre.estgd.ei.es.projectnotification.entity.NotificationStatus;
import pt.ipportalegre.estgd.ei.es.projectnotification.repository.NotificationRepository;
import pt.ipportalegre.estgd.ei.es.projectnotification.sender.NotificationSender;
import pt.ipportalegre.estgd.ei.es.projectnotification.sender.NotificationSenderRegistry;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:deliveryConcurrency;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.sql.init.mode=never"
}, showSql = false)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
// Worker transactions must see committed test data.
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class DeliveryConcurrencyTest {

    @Autowired
    private NotificationRepository repository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void clearQueue() {
        repository.deleteAll();
    }

    @Test
    void twoWorkersCanSendDifferentNotificationsAtTheSameTime() throws Exception {
        Long firstId = enqueue();
        Long secondId = enqueue();
        BlockingSender sender = new BlockingSender(2);
        DeliveryProcessor processor = processor(sender);

        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(processor::processDueNotifications);
            var second = workers.submit(processor::processDueNotifications);
            try {
                assertTrue(sender.awaitStarts(), "Both workers must reach the sender before either is released");
                assertThat(sender.started).containsExactlyInAnyOrder(firstId, secondId);
            } finally {
                sender.release.countDown();
            }
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
        }

        assertThat(sender.started).containsExactlyInAnyOrder(firstId, secondId);
        assertSentOnce(firstId);
        assertSentOnce(secondId);
    }

    @Test
    void secondWorkerSkipsNotificationWhileFirstWorkerIsSendingIt() throws Exception {
        Long id = enqueue();
        BlockingSender sender = new BlockingSender(1);
        DeliveryProcessor processor = processor(sender);

        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(processor::processDueNotifications);
            try {
                assertTrue(sender.awaitStarts(), "First worker must reach the sender");
                var second = workers.submit(processor::processDueNotifications);
                second.get(10, TimeUnit.SECONDS);
                assertThat(sender.started).containsExactly(id);
            } finally {
                sender.release.countDown();
            }
            first.get(10, TimeUnit.SECONDS);
        }

        assertThat(sender.started).containsExactly(id);
        assertSentOnce(id);
    }

    private Long enqueue() {
        return repository.save(new Notification(List.of(), "Test", "Body", NotificationChannel.CONSOLE)).getId();
    }

    private DeliveryProcessor processor(NotificationSender sender) {
        Clock clock = Clock.fixed(Instant.parse("2026-12-11T12:00:00Z"), ZoneOffset.UTC);
        TransactionTemplate transactions = new TransactionTemplate(transactionManager);
        NotificationClaimer claimer = new NotificationClaimer(
                repository, transactions, clock, new PriorityPolicy("5m", "10m"), "5m");
        return new DeliveryProcessor(
                repository, new NotificationSenderRegistry(List.of(sender)), transactions,
                claimer, clock, new RetryPolicy(5, Duration.ofSeconds(30)));
    }

    private void assertSentOnce(Long id) {
        Notification notification = repository.findById(id).orElseThrow();
        assertThat(notification.getStatus()).isEqualTo(NotificationStatus.SENT);
        assertThat(notification.getAttemptCount()).isEqualTo(1);
    }

    private static final class BlockingSender implements NotificationSender {

        private final ConcurrentLinkedQueue<Long> started = new ConcurrentLinkedQueue<>();
        private final CountDownLatch entered;
        private final CountDownLatch release = new CountDownLatch(1);

        private BlockingSender(int expectedStarts) {
            entered = new CountDownLatch(expectedStarts);
        }

        @Override
        public NotificationChannel channel() {
            return NotificationChannel.CONSOLE;
        }

        @Override
        public void send(Notification notification) {
            started.add(notification.getId());
            entered.countDown();
            try {
                assertTrue(release.await(30, TimeUnit.SECONDS), "Test did not release the sender");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Sender was interrupted", e);
            }
        }

        private boolean awaitStarts() throws InterruptedException {
            return entered.await(10, TimeUnit.SECONDS);
        }
    }
}
