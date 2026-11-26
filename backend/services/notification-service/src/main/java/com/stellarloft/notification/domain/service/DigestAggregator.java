package com.stellarloft.notification.domain.service;

import com.stellarloft.notification.support.DigestGroupRow;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** 把「按原始类型的聚合行」合并成「按摘要分组的行」：计数求和，样本取最近一条。 */
public final class DigestAggregator {

    private DigestAggregator() {
    }

    public static List<DigestGroup> merge(List<DigestGroupRow> rows) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        Map<DigestGroupKey, Integer> counts = new EnumMap<>(DigestGroupKey.class);
        Map<DigestGroupKey, DigestGroupRow> samples = new EnumMap<>(DigestGroupKey.class);

        for (DigestGroupRow row : rows) {
            if (row == null) {
                continue;
            }
            int count = row.getItemCount() == null ? 0 : row.getItemCount();
            if (count <= 0) {
                continue;
            }
            DigestGroupKey key = DigestGroupKey.of(row.getType());
            counts.merge(key, count, Integer::sum);
            DigestGroupRow current = samples.get(key);
            if (current == null || isNewer(row, current)) {
                samples.put(key, row);
            }
        }

        List<DigestGroup> groups = new ArrayList<>(counts.size());
        for (Map.Entry<DigestGroupKey, Integer> entry : counts.entrySet()) {
            DigestGroupRow sample = samples.get(entry.getKey());
            groups.add(new DigestGroup(
                    entry.getKey(),
                    entry.getValue(),
                    sample.getActorId(),
                    sample.getContent() == null ? "" : sample.getContent(),
                    sample.getPostId(),
                    sample.getCommentId(),
                    sample.getQuestionId(),
                    sample.getAnswerId(),
                    sample.getAnswerCommentId(),
                    sample.getQuestionCommentId(),
                    sample.getLatestAt()));
        }
        groups.sort(Comparator.comparingInt(DigestGroup::itemCount).reversed()
                .thenComparingInt(group -> group.groupKey().ordinal()));
        return List.copyOf(groups);
    }

    /** 最近时间优先；同时间按 type 字典序（保证结果稳定） */
    private static boolean isNewer(DigestGroupRow candidate, DigestGroupRow current) {
        LocalDateTime a = candidate.getLatestAt();
        LocalDateTime b = current.getLatestAt();
        if (a == null && b == null) {
            return typeOf(candidate).compareTo(typeOf(current)) < 0;
        }
        if (a == null) {
            return false;
        }
        if (b == null) {
            return true;
        }
        int cmp = a.compareTo(b);
        if (cmp != 0) {
            return cmp > 0;
        }
        return typeOf(candidate).compareTo(typeOf(current)) < 0;
    }

    private static String typeOf(DigestGroupRow row) {
        return row.getType() == null ? "" : row.getType();
    }
}