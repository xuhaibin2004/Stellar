package com.stellarloft.notification.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.notification.support.SsePushPublisher;
import com.stellarloft.notification.vo.NotificationResponse;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

/** SSE 连接注册、有界异步写入、心跳与跨实例控制帧。 */
@Slf4j
@Service
public class NotificationStreamService {

    public static final int MAX_CONNECTIONS_PER_USER = 5;
    public static final long HEARTBEAT_SECONDS = 25;
    public static final String DISCONNECT_EVENT = "disconnect";

    static final long WRITE_TIMEOUT_MILLIS = 5_000L;
    static final long SLOW_WRITE_MILLIS = 1_000L;
    static final int MAX_PENDING_WRITES_PER_CONNECTION = 4;
    static final int MAX_CONSECUTIVE_WRITE_FAILURES = 3;
    static final int WRITE_QUEUE_CAPACITY = 512;

    /** notification.sse.write.rejected 的 reason 维度：有限枚举，禁止拼装动态值 */
    static final List<String> REJECT_REASONS = List.of(
            "per_connection_limit", "executor_rejected", "timeout_scheduler_rejected");

    private final Map<Long, List<ConnectionState>> connections = new ConcurrentHashMap<>();
    private final ObjectMapper objectMapper;
    private final ObjectProvider<SsePushPublisher> pushPublisher;
    private final MeterRegistry meterRegistry;
    private final long writeTimeoutMillis;
    private final AtomicInteger activeConnections = new AtomicInteger();
    private final Counter heartbeatSent;
    private final Counter heartbeatFailed;
    private final Counter slowWrites;
    private final Counter writeTimeouts;
    private final ScheduledExecutorService heartbeatExecutor =
            Executors.newSingleThreadScheduledExecutor(runnable -> daemon(runnable, "sse-heartbeat"));
    private final ScheduledExecutorService timeoutExecutor =
            Executors.newSingleThreadScheduledExecutor(runnable -> daemon(runnable, "sse-write-timeout"));
    private final ExecutorService writeExecutor = new ThreadPoolExecutor(
            4, 4, 60L, TimeUnit.SECONDS, new ArrayBlockingQueue<>(WRITE_QUEUE_CAPACITY),
            runnable -> daemon(runnable, "sse-write"), new ThreadPoolExecutor.AbortPolicy());
    private volatile boolean stopping;

    @Autowired
    public NotificationStreamService(ObjectMapper objectMapper, ObjectProvider<SsePushPublisher> pushPublisher,
                                     MeterRegistry meterRegistry) {
        this(objectMapper, pushPublisher, WRITE_TIMEOUT_MILLIS, meterRegistry);
    }

    NotificationStreamService(ObjectMapper objectMapper, ObjectProvider<SsePushPublisher> pushPublisher,
                              long writeTimeoutMillis, MeterRegistry meterRegistry) {
        this.objectMapper = objectMapper;
        this.pushPublisher = pushPublisher;
        this.meterRegistry = meterRegistry;
        this.writeTimeoutMillis = Math.max(50L, writeTimeoutMillis);
        Gauge.builder("notification.sse.connections.active", activeConnections, AtomicInteger::get)
                .description("Currently registered local SSE connections")
                .register(meterRegistry);
        heartbeatSent = Counter.builder("notification.sse.heartbeat.sent")
                .description("Successful SSE heartbeat writes").register(meterRegistry);
        heartbeatFailed = Counter.builder("notification.sse.heartbeat.failed")
                .description("Failed SSE heartbeat writes").register(meterRegistry);
        slowWrites = Counter.builder("notification.sse.write.slow")
                .description("SSE writes exceeding the slow-write threshold").register(meterRegistry);
        writeTimeouts = Counter.builder("notification.sse.write.timeout")
                .description("SSE connections evicted after a write timeout").register(meterRegistry);
        // reason 仅为 per_connection_limit / executor_rejected / timeout_scheduler_rejected 三种有限枚举。
        // 只预注册三个子计数器，不递增：启动后计数必须为 0，否则看板会把注册动作当成真实拒绝。
        for (String reason : REJECT_REASONS) {
            meterRegistry.counter("notification.sse.write.rejected", "reason", reason);
        }
    }

    @PostConstruct
    void startHeartbeat() {
        heartbeatExecutor.scheduleAtFixedRate(this::sendHeartbeat,
                HEARTBEAT_SECONDS, HEARTBEAT_SECONDS, TimeUnit.SECONDS);
    }

    public SseEmitter register(Long userId, int unreadCount) {
        SseEmitter emitter = new SseEmitter(0L);
        ConnectionState state = new ConnectionState(userId, emitter);
        emitter.onCompletion(() -> remove(userId, emitter));
        emitter.onTimeout(() -> remove(userId, emitter));
        emitter.onError(error -> remove(userId, emitter));

        List<ConnectionState> evicted = new ArrayList<>();
        boolean[] initialFrameQueued = new boolean[1];
        List<ConnectionState> current = connections.compute(userId, (key, list) -> {
            if (list == null) {
                list = new ArrayList<>();
            }
            list.add(state);
            activeConnections.incrementAndGet();
            while (list.size() > MAX_CONNECTIONS_PER_USER) {
                ConnectionState oldest = list.remove(0);
                markClosed(oldest);
                evicted.add(oldest);
            }
            // 关键顺序：首帧先进入本连接的有界写队列，compute 返回后实时快照才能看到它。
            // enqueue 只提交异步任务，绝不在此调用阻塞的 emitter.send。
            initialFrameQueued[0] = enqueue(state, "unread", "{\"count\":" + unreadCount + "}");
            return list;
        });
        for (ConnectionState oldest : evicted) {
            close(oldest);
            log.debug("SSE 连接数超限，关闭最旧连接: userId={}", userId);
        }
        if (!initialFrameQueued[0] || state.isClosed()) {
            evict(state);
        }
        log.debug("SSE 连接建立: userId={}, connections={}", userId, current.size());
        return emitter;
    }

    public void push(Long userId, NotificationResponse notification, int unreadCount) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("notification", notification);
        payload.put("unreadCount", unreadCount);
        push(userId, "notification", payload);
    }

    public void push(Long userId, String event, Object payload) {
        String data;
        try {
            data = objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            log.warn("SSE {}事件序列化失败: userId={}", event, userId, e);
            return;
        }
        dispatch(userId, event, data);
    }

    public void deliver(Long userId, String event, String data) {
        if (DISCONNECT_EVENT.equals(event)) {
            disconnectLocal(userId);
            return;
        }
        for (ConnectionState state : snapshot(userId)) {
            if (!enqueue(state, event, data)) {
                evict(state);
            }
        }
    }

    /**
     * 全站广播一条 SSE 事件给所有实例的全部在线连接（如 announcement_popup 强制弹窗）。
     *
     * <p>有序列化失败只记 warn 并放弃：弹窗类广播由 pending-popups 查询兜底，不值得打断调用方。
     */
    public void broadcast(String event, Object payload) {
        String data;
        try {
            data = objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            log.warn("SSE {}事件广播序列化失败", event, e);
            return;
        }
        SsePushPublisher publisher = pushPublisher.getIfAvailable();
        if (publisher == null) {
            deliverBroadcast(event, data);
            return;
        }
        publisher.publishBroadcast(event, data);
    }

    /**
     * 全站广播帧的本机扇出：投递给本实例全部在线连接，跨实例部分由 Redis Pub/Sub 复制。
     *
     * <p>既是 {@code stellar.redis.enabled=true} 时订阅端对 broadcast 帧的落地点，
     * 也是无 Redis 时 {@link #broadcast} 的本地兜底。与 {@link #sendHeartbeat} 相同的
     * 逐用户兜底隔离：单个用户入队失败只记 warn，绝不打断其余用户。
     */
    public void deliverBroadcast(String event, String data) {
        for (Long userId : new HashMap<>(connections).keySet()) {
            try {
                for (ConnectionState state : snapshot(userId)) {
                    if (!enqueue(state, event, data)) {
                        evict(state);
                    }
                }
            } catch (RuntimeException e) {
                log.warn("SSE 全站广播入队失败: userId={}, err={}", userId, e.toString());
            }
        }
    }

    public void disconnect(Long userId) {
        SsePushPublisher publisher = pushPublisher.getIfAvailable();
        if (publisher != null) {
            publisher.publish(userId, DISCONNECT_EVENT, null);
        }
        disconnectLocal(userId);
    }

    public void disconnectLocal(Long userId) {
        List<ConnectionState> removed = detach(userId, state -> true);
        for (ConnectionState state : removed) {
            close(state);
        }
        if (!removed.isEmpty()) {
            log.info("已断开用户全部本机 SSE 连接: userId={}, count={}", userId, removed.size());
        }
    }

    private void dispatch(Long userId, String event, String data) {
        SsePushPublisher publisher = pushPublisher.getIfAvailable();
        if (publisher == null) {
            deliver(userId, event, data);
            return;
        }
        publisher.publish(userId, event, data);
    }

    @PreDestroy
    public void shutdown() {
        stopping = true;
        heartbeatExecutor.shutdownNow();
        timeoutExecutor.shutdownNow();
        writeExecutor.shutdownNow();
        List<ConnectionState> remaining = new ArrayList<>();
        for (Long userId : connections.keySet()) {
            remaining.addAll(detach(userId, state -> true));
        }
        for (ConnectionState state : remaining) {
            close(state);
        }
        log.info("SSE 心跳、写池与所有连接已关闭");
    }

    /**
     * 周期心跳：只入队、不做 I/O，慢连接由写池与写超时淘汰，不会阻塞本线程。
     *
     * <p>每个用户与整个循环都单独兜底：{@code scheduleAtFixedRate} 的任务一旦抛出未捕获异常
     * 就会被永久取消，那样全 JVM 的 SSE 连接都收不到心跳与推送。任何异常只记 warn。
     */
    void sendHeartbeat() {
        for (Long userId : new HashMap<>(connections).keySet()) {
            try {
                for (ConnectionState state : snapshot(userId)) {
                    if (!enqueue(state, null, null)) {
                        evict(state);
                    }
                }
            } catch (RuntimeException e) {
                log.warn("SSE 心跳入队失败: userId={}, err={}", userId, e.toString());
            }
        }
    }

    /**
     * 复制某用户的连接快照。
     *
     * <p>必须在 {@code computeIfPresent} 内复制：{@code register}/{@code detach} 都在这把 per-key
     * 锁里改同一个 ArrayList，而 {@code detach} 的 {@code removeIf} 会先把尾部槽位置空再缩小 size。
     * 锁外 {@code List.copyOf} 会读到 null 并抛 NPE（还会让首帧 unread 与并发推送乱序）。
     */
    private List<ConnectionState> snapshot(Long userId) {
        List<ConnectionState> snapshot = new ArrayList<>();
        connections.computeIfPresent(userId, (key, list) -> {
            snapshot.addAll(list);
            return list;
        });
        return snapshot;
    }

    /** 标记关闭与摘除必须在同一个 per-user compute 中完成；emitter.complete 由调用方在 compute 外执行。 */
    private List<ConnectionState> detach(Long userId, Predicate<ConnectionState> predicate) {
        List<ConnectionState> removed = new ArrayList<>();
        connections.computeIfPresent(userId, (key, list) -> {
            list.removeIf(state -> {
                if (!predicate.test(state)) {
                    return false;
                }
                markClosed(state);
                removed.add(state);
                return true;
            });
            return list.isEmpty() ? null : list;
        });
        return removed;
    }

    /** 入队成功返回 true；超时调度器拒绝时返回 false，调用方在 compute 外淘汰连接。 */
    private boolean enqueue(ConnectionState state, String event, String data) {
        boolean firstPending = false;
        boolean rejected = false;
        boolean executorRejected = false;
        boolean timeoutSchedulingFailed = false;
        synchronized (state.queueMonitor) {
            if (stopping || state.closed.get()) {
                return true;
            }
            if (state.pending.get() >= MAX_PENDING_WRITES_PER_CONNECTION) {
                rejected = true;
            } else {
                state.writes.addLast(new WriteTask(event, data));
                firstPending = state.pending.incrementAndGet() == 1;
                if (firstPending) {
                    state.activeSince = System.currentTimeMillis();
                }
                if (!state.writing) {
                    state.writing = true;
                    try {
                        writeExecutor.execute(() -> drain(state));
                    } catch (RejectedExecutionException e) {
                        state.writes.removeLast();
                        state.writing = false;
                        if (state.pending.decrementAndGet() == 0) {
                            state.activeSince = 0L;
                        }
                        rejected = true;
                        executorRejected = true;
                        reject("executor_rejected");
                    }
                }
                if (firstPending && !rejected) {
                    timeoutSchedulingFailed = !armTimeoutLocked(state);
                }
            }
        }
        if (rejected) {
            if (!executorRejected) {
                reject("per_connection_limit");
            }
            writeRejected(state);
        }
        return !timeoutSchedulingFailed;
    }

    private void drain(ConnectionState state) {
        while (true) {
            WriteTask task;
            synchronized (state.queueMonitor) {
                task = state.writes.pollFirst();
                if (task == null) {
                    state.writing = false;
                    return;
                }
            }
            if (state.closed.get() || stopping) {
                finishWrite(state);
                continue;
            }
            long started = System.nanoTime();
            boolean heartbeat = task.event() == null;
            try {
                send(state, task.event(), task.data());
                state.consecutiveFailures.set(0);
                if (heartbeat) {
                    heartbeatSent.increment();
                }
            } catch (Exception e) {
                if (heartbeat) {
                    heartbeatFailed.increment();
                }
                log.debug("SSE 写入失败: userId={}, reason={}", state.userId, e.getMessage());
                if (state.consecutiveFailures.incrementAndGet() >= MAX_CONSECUTIVE_WRITE_FAILURES) {
                    evict(state);
                }
            } finally {
                long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
                if (elapsedMillis >= SLOW_WRITE_MILLIS) {
                    slowWrites.increment();
                }
                finishWrite(state);
            }
        }
    }

    private void finishWrite(ConnectionState state) {
        boolean timeoutSchedulingFailed = false;
        synchronized (state.queueMonitor) {
            if (state.pending.decrementAndGet() == 0) {
                state.activeSince = 0L;
                cancelTimeoutLocked(state);
            } else if (!state.closed.get()) {
                // 每个连接始终最多一个未取消的 ScheduledFuture；按剩余预算重排，旧代次自动失效。
                timeoutSchedulingFailed = !armTimeoutLocked(state);
            }
        }
        if (timeoutSchedulingFailed) {
            evict(state);
        }
    }

    /** 在 queueMonitor 内调用。 */
    private boolean armTimeoutLocked(ConnectionState state) {
        cancelTimeoutLocked(state);
        long elapsed = Math.max(0L, System.currentTimeMillis() - state.activeSince);
        long delay = Math.max(1L, writeTimeoutMillis - elapsed);
        long generation = state.timeoutGeneration;
        try {
            state.timeoutTask = timeoutExecutor.schedule(() -> timeout(state, generation),
                    delay, TimeUnit.MILLISECONDS);
            return true;
        } catch (RejectedExecutionException e) {
            state.timeoutTask = null;
            reject("timeout_scheduler_rejected");
            return false;
        }
    }

    /** 在 queueMonitor 内调用。 */
    private void cancelTimeoutLocked(ConnectionState state) {
        state.timeoutGeneration++;
        ScheduledFuture<?> task = state.timeoutTask;
        state.timeoutTask = null;
        if (task != null) {
            task.cancel(false);
        }
    }

    private void timeout(ConnectionState state, long generation) {
        boolean expired = false;
        boolean timeoutSchedulingFailed = false;
        synchronized (state.queueMonitor) {
            if (generation != state.timeoutGeneration || state.closed.get() || state.pending.get() == 0) {
                return;
            }
            state.timeoutTask = null;
            long elapsed = System.currentTimeMillis() - state.activeSince;
            if (elapsed >= writeTimeoutMillis) {
                expired = true;
            } else {
                timeoutSchedulingFailed = !armTimeoutLocked(state);
            }
        }
        if (expired) {
            writeTimeouts.increment();
            log.debug("SSE 写入超时，淘汰慢连接: userId={}", state.userId);
            evict(state);
        } else if (timeoutSchedulingFailed) {
            evict(state);
        }
    }

    private void writeRejected(ConnectionState state) {
        if (!state.closed.get() && !stopping
                && state.consecutiveFailures.incrementAndGet() >= MAX_CONSECUTIVE_WRITE_FAILURES) {
            evict(state);
        }
    }

    private void evict(ConnectionState state) {
        for (ConnectionState removed : detach(state.userId, candidate -> candidate == state)) {
            close(removed);
        }
    }

    protected void send(ConnectionState state, String event, String data) throws Exception {
        if (event == null) {
            state.emitter.send(SseEmitter.event().comment("heartbeat"));
            return;
        }
        state.emitter.send(SseEmitter.event().name(event).data(data, MediaType.TEXT_PLAIN));
    }

    public void remove(Long userId, SseEmitter emitter) {
        for (ConnectionState removed : detach(userId, state -> state.emitter == emitter)) {
            close(removed);
        }
    }

    private void remove(Long userId, ConnectionState state) {
        evict(state);
    }

    private void close(ConnectionState state) {
        if (state.completionAttempted.compareAndSet(false, true)) {
            try {
                state.emitter.complete();
            } catch (Exception ignored) {
            }
        }
    }

    /** 只允许在 connections.compute/computeIfPresent 内调用。 */
    private void markClosed(ConnectionState state) {
        if (state.closed.compareAndSet(false, true)) {
            activeConnections.decrementAndGet();
            synchronized (state.queueMonitor) {
                cancelTimeoutLocked(state);
            }
        }
    }

    private void reject(String reason) {
        meterRegistry.counter("notification.sse.write.rejected", "reason", reason).increment();
    }

    private static Thread daemon(Runnable runnable, String name) {
        Thread thread = new Thread(runnable, name);
        thread.setDaemon(true);
        return thread;
    }

    protected static final class ConnectionState {
        protected final Long userId;
        private final SseEmitter emitter;
        private final Object queueMonitor = new Object();
        private final Deque<WriteTask> writes = new ArrayDeque<>();
        private boolean writing;
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final AtomicBoolean completionAttempted = new AtomicBoolean(false);
        private final AtomicInteger pending = new AtomicInteger();
        private final AtomicInteger consecutiveFailures = new AtomicInteger();
        private volatile long activeSince;
        private ScheduledFuture<?> timeoutTask;
        private long timeoutGeneration;

        private ConnectionState(Long userId, SseEmitter emitter) {
            this.userId = userId;
            this.emitter = emitter;
        }

        protected boolean isClosed() {
            return closed.get();
        }

        protected int pendingWrites() {
            return pending.get();
        }

        protected boolean hasTimeoutTask() {
            synchronized (queueMonitor) {
                return timeoutTask != null && !timeoutTask.isDone();
            }
        }
    }

    private record WriteTask(String event, String data) {
    }
}
