package com.stellarloft.notification.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.notification.support.SsePushPublisher;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

class NotificationStreamServiceTest {

    private static final Long USER_ID = 7L;

    @Test
    void registerSendsUnreadEventImmediately() {
        CapturingStreamService service = new CapturingStreamService(noPublisher());
        try {
            service.register(USER_ID, 3);
            await().atMost(java.time.Duration.ofSeconds(2)).until(() -> service.sent.size() == 1);
            assertThat(service.sent).containsExactly("unread:{\"count\":3}");
        } finally {
            service.shutdown();
        }
    }

    @Test
    void deliverFansOutToEveryConnectionOfTheUser() {
        CapturingStreamService service = new CapturingStreamService(noPublisher());
        try {
            service.register(USER_ID, 0);
            service.register(USER_ID, 0);
            await().atMost(java.time.Duration.ofSeconds(2)).until(() -> service.sent.size() == 2);
            service.sent.clear();

            service.deliver(USER_ID, "notification", "{\"a\":1}");

            await().atMost(java.time.Duration.ofSeconds(2)).until(() -> service.sent.size() == 2);
            assertThat(service.sent).containsExactly("notification:{\"a\":1}", "notification:{\"a\":1}");
        } finally {
            service.shutdown();
        }
    }

    @Test
    void deliverIgnoresUsersWithoutConnections() {
        CapturingStreamService service = new CapturingStreamService(noPublisher());
        try {
            service.deliver(USER_ID, "notification", "{}");
            assertThat(service.sent).isEmpty();
        } finally {
            service.shutdown();
        }
    }

    @Test
    void pushPublishesToRedisWhenPublisherIsAvailable() {
        CapturingPublisher publisher = new CapturingPublisher();
        CapturingStreamService service = new CapturingStreamService(publisherProvider(publisher));
        try {
            service.push(USER_ID, "message", Map.of("conversationId", 5L));

            assertThat(service.sent).isEmpty();
            assertThat(publisher.events).containsExactly("message");
            assertThat(publisher.payloads.get(0)).contains("\"conversationId\":5");
        } finally {
            service.shutdown();
        }
    }

    @Test
    void pushDeliversLocallyWhenNoPublisherIsRegistered() {
        CapturingStreamService service = new CapturingStreamService(noPublisher());
        try {
            service.register(USER_ID, 0);
            await().atMost(java.time.Duration.ofSeconds(2)).until(() -> service.sent.size() == 1);
            service.sent.clear();

            service.push(USER_ID, "message", Map.of("conversationId", 5L));

            await().atMost(java.time.Duration.ofSeconds(2)).until(() -> service.sent.size() == 1);
            assertThat(service.sent.get(0)).startsWith("message:");
        } finally {
            service.shutdown();
        }
    }

    @Test
    void broadcastPublishesToRedisWhenPublisherIsAvailable() {
        CapturingPublisher publisher = new CapturingPublisher();
        CapturingStreamService service = new CapturingStreamService(publisherProvider(publisher));
        try {
            service.broadcast("announcement_popup", Map.of("announcementId", 1L, "title", "维护公告"));

            assertThat(publisher.broadcastEvents).containsExactly("announcement_popup");
            assertThat(publisher.broadcastPayloads).hasSize(1);
            assertThat(publisher.broadcastPayloads.get(0))
                    .contains("\"announcementId\":1")
                    .contains("\"title\":\"维护公告\"");
            // 定向通道不得被全站广播误用
            assertThat(publisher.events).isEmpty();
            assertThat(service.sent).isEmpty();
        } finally {
            service.shutdown();
        }
    }

    @Test
    void broadcastDeliversLocallyToEveryRegisteredUserWhenNoPublisher() {
        CapturingStreamService service = new CapturingStreamService(noPublisher());
        try {
            service.register(1L, 0);
            service.register(2L, 0);
            await().atMost(java.time.Duration.ofSeconds(2)).until(() -> service.sent.size() == 2);
            service.sent.clear();

            service.broadcast("announcement_popup", Map.of("announcementId", 1L));

            await().atMost(java.time.Duration.ofSeconds(2)).until(() ->
                    service.sent.stream().filter(frame -> frame.startsWith("announcement_popup:")).count() == 2);
            assertThat(service.sent).containsExactly(
                    "announcement_popup:{\"announcementId\":1}",
                    "announcement_popup:{\"announcementId\":1}");
        } finally {
            service.shutdown();
        }
    }

    @Test
    void deliverBroadcastFansOutToAllConnectedUsers() {
        CapturingStreamService service = new CapturingStreamService(noPublisher());
        try {
            service.register(1L, 0);
            service.register(2L, 0);
            await().atMost(java.time.Duration.ofSeconds(2)).until(() -> service.sent.size() == 2);
            service.sent.clear();

            service.deliverBroadcast("announcement_popup", "{\"announcementId\":9}");

            await().atMost(java.time.Duration.ofSeconds(2)).until(() -> service.sent.size() == 2);
            assertThat(service.sent).containsExactly(
                    "announcement_popup:{\"announcementId\":9}",
                    "announcement_popup:{\"announcementId\":9}");
        } finally {
            service.shutdown();
        }
    }

    @Test
    void broadcastWithUnserializablePayloadIsSkippedWithoutDispatch() {
        CapturingPublisher publisher = new CapturingPublisher();
        CapturingStreamService service = new CapturingStreamService(publisherProvider(publisher));
        try {
            // new Object() 无任何属性，默认 ObjectMapper 的 FAIL_ON_EMPTY_BEANS 抛 JsonProcessingException
            service.broadcast("announcement_popup", new Object());

            assertThat(publisher.broadcastEvents).isEmpty();
            assertThat(service.sent).isEmpty();
        } finally {
            service.shutdown();
        }
    }

    @Test
    void disconnectBroadcastsControlFrameClosesLocalConnectionsAndIsIdempotent() {
        CapturingPublisher publisher = new CapturingPublisher();
        CapturingStreamService service = new CapturingStreamService(publisherProvider(publisher));
        try {
            service.register(USER_ID, 0);
            service.register(USER_ID, 0);
            await().atMost(java.time.Duration.ofSeconds(2)).until(() -> service.sent.size() == 2);
            service.sent.clear();

            service.disconnect(USER_ID);
            service.deliver(USER_ID, "notification", "{}");
            service.disconnect(USER_ID);

            assertThat(service.sent).isEmpty();
            assertThat(publisher.events).containsExactly(NotificationStreamService.DISCONNECT_EVENT,
                    NotificationStreamService.DISCONNECT_EVENT);
            assertThat(publisher.payloads).containsExactly(null, null);
        } finally {
            service.shutdown();
        }
    }

    @Test
    void disconnectPublishFailurePropagates() {
        // 接口新增 publishBroadcast 后不再是函数式接口，改用匿名实现让两个方向都同样失败
        SsePushPublisher failing = new SsePushPublisher() {
            @Override
            public void publish(Long recipientId, String event, String payload) {
                throw new BizException(ErrorCode.INTERNAL_ERROR, "redis down");
            }

            @Override
            public void publishBroadcast(String event, String payload) {
                throw new BizException(ErrorCode.INTERNAL_ERROR, "redis down");
            }
        };
        CapturingStreamService service = new CapturingStreamService(publisherProvider(failing));
        try {
            assertThatThrownBy(() -> service.disconnect(USER_ID)).isInstanceOf(BizException.class);
        } finally {
            service.shutdown();
        }
    }

    @Test
    void concurrentRegisterAndRemoveKeepConnectionLimitAndSnapshotsSafe() throws Exception {
        CapturingStreamService service = new CapturingStreamService(noPublisher());
        ExecutorService workers = Executors.newFixedThreadPool(8);
        try {
            List<Future<SseEmitter>> registrations = new ArrayList<>();
            for (int i = 0; i < 40; i++) {
                registrations.add(workers.submit(() -> service.register(USER_ID, 0)));
            }
            List<SseEmitter> emitters = new ArrayList<>();
            for (Future<SseEmitter> registration : registrations) {
                emitters.add(registration.get(2, TimeUnit.SECONDS));
            }
            service.sent.clear();
            service.deliver(USER_ID, "notification", "{}");
            await().atMost(java.time.Duration.ofSeconds(2)).until(() ->
                    service.sent.stream().filter(value -> value.startsWith("notification:")).count() == 5);

            List<Future<?>> removals = new ArrayList<>();
            for (SseEmitter emitter : emitters) {
                removals.add(workers.submit(() -> service.remove(USER_ID, emitter)));
            }
            for (Future<?> removal : removals) {
                removal.get(2, TimeUnit.SECONDS);
            }
            long notificationFrames = service.sent.stream().filter(value -> value.startsWith("notification:")).count();
            service.deliver(USER_ID, "notification", "{}");
            Thread.sleep(100L);
            assertThat(service.sent.stream().filter(value -> value.startsWith("notification:")).count())
                    .isEqualTo(notificationFrames);
        } finally {
            workers.shutdownNow();
            service.shutdown();
        }
    }

    @Test
    void slowEmitterDoesNotBlockHeartbeatSubmissionOrOtherUsers() throws Exception {
        BlockingStreamService service = new BlockingStreamService(noPublisher());
        try {
            service.register(1L, 0);
            service.register(2L, 0);
            await().atMost(java.time.Duration.ofSeconds(2)).until(() -> service.sent.size() == 2);
            service.sent.clear();
            service.blockNotification = true;
            service.deliver(1L, "notification", "blocked");
            assertThat(service.notificationEntered.await(2, TimeUnit.SECONDS)).isTrue();

            long start = System.nanoTime();
            service.sendHeartbeat();
            assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)).isLessThan(500L);
            await().atMost(java.time.Duration.ofSeconds(2)).until(() -> service.sent.contains("2:heartbeat:null"));
        } finally {
            service.releaseNotification.countDown();
            service.releaseHeartbeat.countDown();
            service.shutdown();
        }
    }

    @Test
    void timedOutSlowEmitterIsEvictedAndWritesRemainSerial() throws Exception {
        BlockingStreamService service = new BlockingStreamService(noPublisher(), 150L);
        try {
            service.register(USER_ID, 0);
            await().atMost(java.time.Duration.ofSeconds(2)).until(() -> service.sent.size() == 1);
            service.sent.clear();
            service.blockNotification = true;

            service.deliver(USER_ID, "notification", "one");
            assertThat(service.notificationEntered.await(2, TimeUnit.SECONDS)).isTrue();
            service.deliver(USER_ID, "notification", "two");
            Thread.sleep(250L);
            service.releaseNotification.countDown();
            await().atMost(java.time.Duration.ofSeconds(2)).until(() -> service.notificationFinished.getCount() == 0);

            service.deliver(USER_ID, "notification", "three");
            Thread.sleep(100L);
            assertThat(service.notificationWrites.get()).isEqualTo(1);
            assertThat(service.maxConcurrentNotificationWrites.get()).isEqualTo(1);
        } finally {
            service.releaseNotification.countDown();
            service.shutdown();
        }
    }

    @Test
    void rejectedWriteMetricStartsAtZeroAndCountsByReason() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        CapturingStreamService service = new CapturingStreamService(noPublisher(), registry);
        try {
            // 构造器只预注册 reason 维度，不能把注册当成一次真实拒绝
            for (String reason : NotificationStreamService.REJECT_REASONS) {
                assertThat(registry.get("notification.sse.write.rejected")
                        .tag("reason", reason).counter().count()).isZero();
            }
            service.register(USER_ID, 0);
            await().atMost(java.time.Duration.ofSeconds(2)).until(() -> service.sent.size() == 1);
            service.sent.clear();
            service.blockNotification = true;

            // 第 5 帧起超过 MAX_PENDING_WRITES_PER_CONNECTION，必须记 per_connection_limit
            for (int i = 0; i < NotificationStreamService.MAX_PENDING_WRITES_PER_CONNECTION + 2; i++) {
                service.deliver(USER_ID, "notification", "frame-" + i);
            }
            await().atMost(java.time.Duration.ofSeconds(2)).until(() ->
                    registry.get("notification.sse.write.rejected")
                            .tag("reason", "per_connection_limit").counter().count() > 0);
        } finally {
            service.blockNotification = false;
            service.releaseNotification.countDown();
            service.shutdown();
        }
    }

    @Test
    void heartbeatSurvivesConcurrentRegisterAndRemove() throws Exception {
        CapturingStreamService service = new CapturingStreamService(noPublisher());
        ExecutorService workers = Executors.newFixedThreadPool(6);
        try {
            List<Future<?>> tasks = new ArrayList<>();
            for (int i = 0; i < 60; i++) {
                tasks.add(workers.submit(() -> {
                    SseEmitter emitter = service.register(USER_ID, 0);
                    service.remove(USER_ID, emitter);
                }));
                // 与 register/remove 并发心跳：快照若在 compute 之外复制活 ArrayList 会抛 NPE
                tasks.add(workers.submit(service::sendHeartbeat));
            }
            for (Future<?> task : tasks) {
                task.get(5, TimeUnit.SECONDS);
            }
            service.sendHeartbeat();
        } finally {
            workers.shutdownNow();
            service.shutdown();
        }
    }

    private static ObjectProvider<SsePushPublisher> noPublisher() {
        return new DefaultListableBeanFactory().getBeanProvider(SsePushPublisher.class);
    }

    private static ObjectProvider<SsePushPublisher> publisherProvider(SsePushPublisher publisher) {
        DefaultListableBeanFactory factory = new DefaultListableBeanFactory();
        factory.registerSingleton("ssePushPublisher", publisher);
        return factory.getBeanProvider(SsePushPublisher.class);
    }

    private static final class CapturingStreamService extends NotificationStreamService {
        private final List<String> sent = new CopyOnWriteArrayList<>();
        private final CountDownLatch releaseNotification = new CountDownLatch(1);
        private volatile boolean blockNotification;

        private CapturingStreamService(ObjectProvider<SsePushPublisher> publisher) {
            this(publisher, new SimpleMeterRegistry());
        }

        private CapturingStreamService(ObjectProvider<SsePushPublisher> publisher, MeterRegistry registry) {
            super(new ObjectMapper(), publisher, registry);
        }

        @Override
        protected void send(ConnectionState state, String event, String data) throws Exception {
            if ("notification".equals(event) && blockNotification) {
                releaseNotification.await(2, TimeUnit.SECONDS);
            }
            sent.add(event + ":" + data);
        }
    }

    private static final class BlockingStreamService extends NotificationStreamService {
        private final List<String> sent = new CopyOnWriteArrayList<>();
        private final CountDownLatch heartbeatEntered = new CountDownLatch(1);
        private final CountDownLatch releaseHeartbeat = new CountDownLatch(1);
        private final CountDownLatch notificationEntered = new CountDownLatch(1);
        private final CountDownLatch releaseNotification = new CountDownLatch(1);
        private final CountDownLatch notificationFinished = new CountDownLatch(1);
        private final AtomicInteger notificationWrites = new AtomicInteger();
        private final AtomicInteger concurrentNotificationWrites = new AtomicInteger();
        private final AtomicInteger maxConcurrentNotificationWrites = new AtomicInteger();
        private volatile boolean blockNotification;

        private BlockingStreamService(ObjectProvider<SsePushPublisher> publisher) {
            this(publisher, NotificationStreamService.WRITE_TIMEOUT_MILLIS);
        }

        private BlockingStreamService(ObjectProvider<SsePushPublisher> publisher, long timeoutMillis) {
            super(new ObjectMapper(), publisher, timeoutMillis, new SimpleMeterRegistry());
        }

        @Override
        protected void send(ConnectionState state, String event, String data) throws Exception {
            if (event == null && state.userId == 1L) {
                heartbeatEntered.countDown();
                releaseHeartbeat.await(2, TimeUnit.SECONDS);
            }
            if ("notification".equals(event) && blockNotification) {
                int concurrent = concurrentNotificationWrites.incrementAndGet();
                maxConcurrentNotificationWrites.accumulateAndGet(concurrent, Math::max);
                notificationWrites.incrementAndGet();
                notificationEntered.countDown();
                try {
                    releaseNotification.await(2, TimeUnit.SECONDS);
                } finally {
                    concurrentNotificationWrites.decrementAndGet();
                    notificationFinished.countDown();
                }
            }
            String sentEvent = event == null ? "heartbeat" : event;
            sent.add(state.userId + ":" + sentEvent + ":" + data);
        }
    }

    private static final class CapturingPublisher implements SsePushPublisher {
        private final List<String> events = new CopyOnWriteArrayList<>();
        private final List<String> payloads = new CopyOnWriteArrayList<>();
        private final List<String> broadcastEvents = new CopyOnWriteArrayList<>();
        private final List<String> broadcastPayloads = new CopyOnWriteArrayList<>();

        @Override
        public void publish(Long recipientId, String event, String jsonPayload) {
            events.add(event);
            payloads.add(jsonPayload);
        }

        @Override
        public void publishBroadcast(String event, String jsonPayload) {
            broadcastEvents.add(event);
            broadcastPayloads.add(jsonPayload);
        }
    }
}
