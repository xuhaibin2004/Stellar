package com.stellarloft.moderation.api;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 快照与信号契约的形状约束。
 *
 * <p>这里用反射断言 <b>record 分量名与个数</b>，不是形式主义：`SensitiveWordSyncSignal` 走 Redis
 * Pub/Sub，`SensitiveWordEntry` 走内网 Feign——只要有人「顺手」往信号里加一个 {@code words} 字段，
 * 敏感词原文就会出现在 Redis 消息体、慢查询日志与链路追踪里。编译不会报错，评审也可能漏看，
 * 所以用一条会在 CI 变红的断言把它钉死。
 */
class SensitiveWordSnapshotTest {

    @Test
    void syncSignalCarriesVersionOnly() {
        assertThat(componentNames(SensitiveWordSyncSignal.class))
                .as("信号里绝不能出现词条字段")
                .containsExactly("version", "publishedAt", "reason");
    }

    @Test
    void entryExposesOnlyWordAndMode() {
        // 原始录入文本、分类、备注、操作人一律不下发
        assertThat(componentNames(SensitiveWordEntry.class))
                .containsExactly("normalizedWord", "matchMode");
    }

    @Test
    void snapshotShapeIsStable() {
        assertThat(componentNames(SensitiveWordSnapshot.class))
                .containsExactly("version", "updatedAt", "changed", "words");
    }

    @Test
    void entryDefaultsToContainsAndRejectsBlankWord() {
        assertThat(SensitiveWordEntry.of("spam").matchMode())
                .isEqualTo(SensitiveWordConstants.MATCH_MODE_CONTAINS);
        // 非法模式回退从严，而不是抛异常打挂反序列化
        assertThat(new SensitiveWordEntry("spam", "regex").matchMode())
                .isEqualTo(SensitiveWordConstants.MATCH_MODE_CONTAINS);
        assertThat(new SensitiveWordEntry("av", "whole_word").matchMode())
                .isEqualTo(SensitiveWordConstants.MATCH_MODE_WHOLE_WORD);
        assertThat(new SensitiveWordEntry("av", null).matchMode())
                .isEqualTo(SensitiveWordConstants.MATCH_MODE_CONTAINS);

        assertThatThrownBy(() -> new SensitiveWordEntry("  ", "CONTAINS"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SensitiveWordEntry(null, "CONTAINS"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void entryToStringNeverLeaksTheWord() {
        assertThat(SensitiveWordEntry.of("赌博").toString())
                .doesNotContain("赌博")
                .contains("len=2");
    }

    @Test
    void snapshotNullWordsBecomeEmptyList() {
        SensitiveWordSnapshot snapshot = new SensitiveWordSnapshot(3L, null, true, null);
        assertThat(snapshot.words()).isEmpty();
        assertThat(snapshot.changed()).isTrue();
    }

    @Test
    void snapshotCopiesWordsSoCallersCannotMutateTheContract() {
        List<SensitiveWordEntry> mutable = new ArrayList<>();
        mutable.add(SensitiveWordEntry.of("spam"));
        SensitiveWordSnapshot snapshot = new SensitiveWordSnapshot(1L, null, true, mutable);

        mutable.add(SensitiveWordEntry.of("广告"));
        assertThat(snapshot.words()).hasSize(1);
        assertThatThrownBy(() -> snapshot.words().add(SensitiveWordEntry.of("x")))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void unchangedFactoryProducesTheLightweightResponse() {
        LocalDateTime updatedAt = LocalDateTime.of(2026, 11, 30, 12, 0);
        SensitiveWordSnapshot snapshot = SensitiveWordSnapshot.unchanged(9L, updatedAt);

        assertThat(snapshot.version()).isEqualTo(9L);
        assertThat(snapshot.updatedAt()).isEqualTo(updatedAt);
        assertThat(snapshot.changed()).isFalse();
        assertThat(snapshot.words()).isEmpty();
    }

    @Test
    void nowFactoryStampsPublishTimeAndKeepsReason() {
        SensitiveWordSyncSignal signal = SensitiveWordSyncSignal.now(12L, ModerationAction.SENSITIVE_WORD_CREATE);

        assertThat(signal.version()).isEqualTo(12L);
        assertThat(signal.reason()).isEqualTo(ModerationAction.SENSITIVE_WORD_CREATE);
        assertThat(signal.publishedAt()).isNotBlank();
        // reason 为空时归一成空串，避免下游 NPE
        assertThat(new SensitiveWordSyncSignal(1L, "x", null).reason()).isEmpty();
    }

    private static List<String> componentNames(Class<?> type) {
        return Arrays.stream(type.getRecordComponents())
                .map(component -> component.getName())
                .collect(Collectors.toList());
    }
}
