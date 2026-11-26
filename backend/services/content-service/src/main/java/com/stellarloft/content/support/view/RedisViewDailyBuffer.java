package com.stellarloft.content.support.view;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 多实例按日浏览行缓冲：{@code SADD view:rows:post "{date}|{id}|{viewerKey}"}。
 *
 * <p>集合整体设置 2 天 TTL，回刷成功后按成员精确 SREM。多实例同时 peek 同一批成员时
 * 会重复尝试插入，由日表唯一键 + INSERT IGNORE 保证幂等。
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "true")
public class RedisViewDailyBuffer implements ViewDailyBuffer {

    private static final String RECORD_LUA = """
            redis.call('SADD', KEYS[1], ARGV[1])
            redis.call('PEXPIRE', KEYS[1], ARGV[2])
            return 1
            """;

    private static final RedisScript<Long> RECORD_SCRIPT = script(RECORD_LUA);

    private final StringRedisTemplate redis;

    public RedisViewDailyBuffer(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public void recordPost(long postId, String viewerKey, LocalDate date) {
        record(ViewKeys.POST_ROWS, ViewKeys.rowMember(date, postId, viewerKey));
    }

    @Override
    public void recordQuestion(long questionId, String viewerKey, LocalDate date) {
        record(ViewKeys.QUESTION_ROWS, ViewKeys.rowMember(date, questionId, viewerKey));
    }

    private void record(String key, String member) {
        redis.execute(RECORD_SCRIPT, List.of(key), member,
                Long.toString(Math.max(1L, ViewKeys.ROW_BUFFER_TTL.toMillis())));
    }

    @Override
    public List<ViewDailyRow> peekPostRows() {
        return peek(ViewKeys.POST_ROWS);
    }

    @Override
    public List<ViewDailyRow> peekQuestionRows() {
        return peek(ViewKeys.QUESTION_ROWS);
    }

    private List<ViewDailyRow> peek(String key) {
        Set<String> members = redis.opsForSet().members(key);
        if (members == null || members.isEmpty()) {
            return List.of();
        }
        List<ViewDailyRow> rows = new ArrayList<>(members.size());
        for (String member : members) {
            ViewDailyRow row = ViewKeys.parseRowMember(member);
            if (row == null) {
                log.warn("浏览日行缓冲中存在非法成员，已清理: key={}, member={}", key, member);
                redis.opsForSet().remove(key, member);
                continue;
            }
            rows.add(row);
        }
        return rows;
    }

    @Override
    public void ackPostRows(List<ViewDailyRow> rows) {
        ack(ViewKeys.POST_ROWS, rows);
    }

    @Override
    public void ackQuestionRows(List<ViewDailyRow> rows) {
        ack(ViewKeys.QUESTION_ROWS, rows);
    }

    private void ack(String key, List<ViewDailyRow> rows) {
        if (rows == null || rows.isEmpty()) {
            return;
        }
        Object[] members = rows.stream()
                .map(row -> ViewKeys.rowMember(row.viewDate(), row.contentId(), row.viewerKey()))
                .toArray();
        redis.opsForSet().remove(key, members);
    }

    @Override
    public void discardPost(long postId) {
        discard(ViewKeys.POST_ROWS, postId);
    }

    @Override
    public void discardQuestion(long questionId) {
        discard(ViewKeys.QUESTION_ROWS, questionId);
    }

    private void discard(String key, long contentId) {
        Set<String> members = redis.opsForSet().members(key);
        if (members == null) {
            return;
        }
        Object[] matching = members.stream()
                .filter(member -> {
                    ViewDailyRow row = ViewKeys.parseRowMember(member);
                    return row != null && row.contentId() == contentId;
                })
                .toArray();
        if (matching.length > 0) {
            redis.opsForSet().remove(key, matching);
        }
    }

    private static RedisScript<Long> script(String text) {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setScriptText(text);
        script.setResultType(Long.class);
        return script;
    }
}
