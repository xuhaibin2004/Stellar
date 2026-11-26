package com.stellarloft.content.support.view;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 单实例按日浏览行缓冲：{@code stellar.redis.enabled=false} 时的降级实现。
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "false", matchIfMissing = true)
public class InMemoryViewDailyBuffer implements ViewDailyBuffer {

    private final Set<String> postRows = ConcurrentHashMap.newKeySet();
    private final Set<String> questionRows = ConcurrentHashMap.newKeySet();

    @Override
    public void recordPost(long postId, String viewerKey, LocalDate date) {
        postRows.add(ViewKeys.rowMember(date, postId, viewerKey));
    }

    @Override
    public void recordQuestion(long questionId, String viewerKey, LocalDate date) {
        questionRows.add(ViewKeys.rowMember(date, questionId, viewerKey));
    }

    @Override
    public List<ViewDailyRow> peekPostRows() {
        return peek(postRows);
    }

    @Override
    public List<ViewDailyRow> peekQuestionRows() {
        return peek(questionRows);
    }

    private List<ViewDailyRow> peek(Set<String> members) {
        List<ViewDailyRow> rows = new ArrayList<>(members.size());
        for (String member : members) {
            ViewDailyRow row = ViewKeys.parseRowMember(member);
            if (row == null) {
                log.warn("浏览日行缓冲中存在非法成员，已清理: member={}", member);
                members.remove(member);
                continue;
            }
            rows.add(row);
        }
        return rows;
    }

    @Override
    public void ackPostRows(List<ViewDailyRow> rows) {
        ack(postRows, rows);
    }

    @Override
    public void ackQuestionRows(List<ViewDailyRow> rows) {
        ack(questionRows, rows);
    }

    private void ack(Set<String> members, List<ViewDailyRow> rows) {
        if (rows == null || rows.isEmpty()) {
            return;
        }
        for (ViewDailyRow row : rows) {
            members.remove(ViewKeys.rowMember(row.viewDate(), row.contentId(), row.viewerKey()));
        }
    }

    @Override
    public void discardPost(long postId) {
        discard(postRows, postId);
    }

    @Override
    public void discardQuestion(long questionId) {
        discard(questionRows, questionId);
    }

    private void discard(Set<String> members, long contentId) {
        members.removeIf(member -> {
            ViewDailyRow row = ViewKeys.parseRowMember(member);
            return row != null && row.contentId() == contentId;
        });
    }

    /** 仅供单测断言待落库行数 */
    int pendingPostRows() {
        return postRows.size();
    }

    /** 仅供单测断言待落库行数 */
    int pendingQuestionRows() {
        return questionRows.size();
    }
}
