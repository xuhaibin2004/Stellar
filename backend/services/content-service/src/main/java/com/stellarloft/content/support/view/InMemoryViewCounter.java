package com.stellarloft.content.support.view;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 单实例降级计数，仅 best-effort；进程重启会丢失尚未回刷的增量。
 */
@Component
@ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "false", matchIfMissing = true)
public class InMemoryViewCounter implements ViewCounter {

    private final ConcurrentHashMap<Long, Bucket> posts = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Bucket> questions = new ConcurrentHashMap<>();
    private final Clock clock;

    public InMemoryViewCounter() {
        this(Clock.systemUTC());
    }

    InMemoryViewCounter(Clock clock) {
        this.clock = clock;
    }

    @Override
    public void incrementPost(long postId) {
        bucket(posts, postId).increment();
    }

    @Override
    public void incrementQuestion(long questionId) {
        bucket(questions, questionId).increment();
    }

    @Override
    public Map<Long, ViewCountDelta> claimPostCounts(int limit) {
        return claim(posts, limit);
    }

    @Override
    public Map<Long, ViewCountDelta> claimQuestionCounts(int limit) {
        return claim(questions, limit);
    }

    private Map<Long, ViewCountDelta> claim(ConcurrentHashMap<Long, Bucket> buckets, int limit) {
        Map<Long, ViewCountDelta> result = new HashMap<>();
        if (limit <= 0) {
            return result;
        }
        buckets.entrySet().stream().sorted(Map.Entry.comparingByKey()).limit(limit).forEach(entry -> {
            ViewCountDelta delta = entry.getValue().claim(entry.getKey(), clock);
            if (delta != null) {
                result.put(entry.getKey(), delta);
            }
        });
        return result;
    }

    @Override
    public long pendingPostCount() {
        return pendingCount(posts);
    }

    @Override
    public long pendingQuestionCount() {
        return pendingCount(questions);
    }

    private static long pendingCount(ConcurrentHashMap<Long, Bucket> buckets) {
        long pending = 0;
        for (Bucket bucket : buckets.values()) {
            synchronized (bucket) {
                if (bucket.count > 0) {
                    pending++;
                }
            }
        }
        return pending;
    }

    @Override
    public boolean ackPost(String receiptToken, long postId) {
        Bucket bucket = posts.get(postId);
        return bucket != null && bucket.ack(receiptToken);
    }

    @Override
    public boolean ackQuestion(String receiptToken, long questionId) {
        Bucket bucket = questions.get(questionId);
        return bucket != null && bucket.ack(receiptToken);
    }

    @Override
    public boolean renewPost(String receiptToken, long postId) {
        Bucket bucket = posts.get(postId);
        return bucket != null && bucket.renew(receiptToken, clock);
    }

    @Override
    public boolean renewQuestion(String receiptToken, long questionId) {
        Bucket bucket = questions.get(questionId);
        return bucket != null && bucket.renew(receiptToken, clock);
    }

    @Override
    public void discardPost(long postId) {
        posts.remove(postId);
    }

    @Override
    public void discardQuestion(long questionId) {
        questions.remove(questionId);
    }

    private static Bucket bucket(ConcurrentHashMap<Long, Bucket> buckets, long id) {
        return buckets.computeIfAbsent(id, ignored -> new Bucket());
    }

    private static final class Bucket {
        private long count;
        private String token;
        private long receiptDelta;
        private long leaseUntil;

        private synchronized void increment() {
            count++;
        }

        private synchronized ViewCountDelta claim(long contentId, Clock clock) {
            long now = clock.millis();
            if (count <= 0) {
                return null;
            }
            if (token == null) {
                token = UUID.randomUUID().toString().replace("-", "");
                receiptDelta = count;
            } else if (leaseUntil > now) {
                return null;
            }
            leaseUntil = now + ViewKeys.VIEW_LEASE.toMillis();
            return new ViewCountDelta(contentId, receiptDelta, token);
        }

        private synchronized boolean ack(String receiptToken) {
            if (token == null || !token.equals(receiptToken)) {
                return false;
            }
            count -= receiptDelta;
            token = null;
            receiptDelta = 0;
            leaseUntil = 0;
            return true;
        }

        private synchronized boolean renew(String receiptToken, Clock clock) {
            if (token == null || !token.equals(receiptToken)) {
                return false;
            }
            leaseUntil = clock.millis() + ViewKeys.VIEW_LEASE.toMillis();
            return true;
        }
    }
}
