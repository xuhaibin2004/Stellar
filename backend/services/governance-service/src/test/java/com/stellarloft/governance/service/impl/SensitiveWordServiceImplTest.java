package com.stellarloft.governance.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.lexicon.NoopSensitiveWordSyncPublisher;
import com.stellarloft.common.lexicon.RedisSensitiveWordSyncPublisher;
import com.stellarloft.common.lexicon.SensitiveWordSyncCoordinator;
import com.stellarloft.common.lexicon.SensitiveWordSyncPublisher;
import com.stellarloft.common.sensitive.SensitiveWordMatcher;
import com.stellarloft.governance.dto.SensitiveWordBatchStatusRequest;
import com.stellarloft.governance.dto.SensitiveWordCreateRequest;
import com.stellarloft.governance.dto.SensitiveWordUpdateRequest;
import com.stellarloft.governance.entity.SensitiveWord;
import com.stellarloft.governance.map.SensitiveWordMapper;
import com.stellarloft.governance.map.SensitiveWordMetaMapper;
import com.stellarloft.governance.service.ModerationLogService;
import com.stellarloft.governance.support.TestObjectProviders;
import com.stellarloft.governance.vo.AdminSensitiveWordItem;
import com.stellarloft.governance.vo.SensitiveWordLexiconStatusResponse;
import com.stellarloft.moderation.api.ModerationAction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 词库治理的单元级语义（Mockito）：校验顺序、审计脱敏、降级与提交后副作用。
 *
 * <p>真实 SQL 行为在 {@link SensitiveWordSqlTest} 里验证；这里只盯那些「不必开数据库就能钉死」
 * 的契约——尤其是「审计 detail 绝不出现词条」与「没有协调器/发布器时也不能 NPE」。
 */
class SensitiveWordServiceImplTest {

    private static final long ADMIN = 9L;
    private static final long ROW_ID = 100L;
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 1, 10, 0);

    private SensitiveWordMapper wordMapper;
    private SensitiveWordMetaMapper metaMapper;
    private ModerationLogService logService;
    private SensitiveWordSyncCoordinator coordinator;
    private SensitiveWordSyncPublisher publisher;
    private SensitiveWordMatcher matcher;
    private SensitiveWordServiceImpl service;
    private SensitiveWord lastInserted;

    @BeforeEach
    void setUp() {
        wordMapper = mock(SensitiveWordMapper.class);
        metaMapper = mock(SensitiveWordMetaMapper.class);
        logService = mock(ModerationLogService.class);
        coordinator = mock(SensitiveWordSyncCoordinator.class);
        publisher = mock(SensitiveWordSyncPublisher.class);
        matcher = new SensitiveWordMatcher("");
        // 默认实例：协调器与发布器都不存在（等价于 lexicon 关闭 / Redis 关闭的降级形态）
        service = newService(TestObjectProviders.empty(), TestObjectProviders.empty());
        // insert 必须回填雪花 ID，否则 create 末尾的 requireRow 拿不到行
        when(wordMapper.insert(any(SensitiveWord.class))).thenAnswer(invocation -> {
            SensitiveWord row = invocation.getArgument(0);
            row.setId(ROW_ID);
            lastInserted = row;
            return 1;
        });
        when(wordMapper.selectById(ROW_ID)).thenAnswer(invocation -> lastInserted);
    }

    private SensitiveWordServiceImpl newService(ObjectProvider<SensitiveWordSyncCoordinator> coordinatorProvider,
                                               ObjectProvider<SensitiveWordSyncPublisher> publisherProvider) {
        return new SensitiveWordServiceImpl(wordMapper, metaMapper, logService, matcher,
                coordinatorProvider, publisherProvider,
                // 静态基线留空：本类的用例只关心动态词库与审计/降级语义
                "",
                Clock.fixed(NOW.atZone(ZoneId.of("Asia/Shanghai")).toInstant(), ZoneId.of("Asia/Shanghai")));
    }

    // ===== 保密 =====

    @Test
    @DisplayName("审计 detail 只写长度与元信息，绝不含词条原文")
    void auditDetailNeverContainsTheWord() {
        String secret = "极端违规样本ABC";
        SensitiveWord row = row(ROW_ID, secret, "极端违规样本abc", "ABUSE", "CONTAINS", 1);
        when(wordMapper.selectById(ROW_ID)).thenReturn(row);

        service.update(ADMIN, ROW_ID, new SensitiveWordUpdateRequest(secret, null, null, null));

        verify(logService).record(eq(ADMIN), eq(ModerationAction.SENSITIVE_WORD_UPDATE),
                eq("SENSITIVE_WORD"), eq(ROW_ID),
                argThat(detail -> detail != null
                        && !detail.contains(secret)
                        && !detail.contains("极端违规")
                        && detail.contains("wordLen=" + secret.length())
                        && detail.contains("category=ABUSE")));
    }

    @Test
    @DisplayName("审计的 targetType 恒为 SENSITIVE_WORD（不是按首个下划线切出的 SENSITIVE）")
    void auditUsesTheSensitiveWordTargetType() {
        SensitiveWord row = row(ROW_ID, "alpha", "alpha", "OTHER", "CONTAINS", 1);
        when(wordMapper.selectById(ROW_ID)).thenReturn(row);

        service.update(ADMIN, ROW_ID, new SensitiveWordUpdateRequest("alpha", null, null, null));

        verify(logService).record(anyLong(), anyString(), eq("SENSITIVE_WORD"), anyLong(), anyString());
    }

    // ===== 校验顺序 =====

    @Test
    @DisplayName("非法分类在进库前就被拦成 400，一行都不写")
    void illegalCategoryIsRejectedBeforeAnyWrite() {
        assertThatThrownBy(() -> service.create(ADMIN,
                new SensitiveWordCreateRequest("alpha", "GALLERY", null, true, null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));

        verify(wordMapper, never()).insert(any(SensitiveWord.class));
        verify(logService, never()).record(anyLong(), anyString(), anyString(), anyLong(), anyString());
    }

    @Test
    @DisplayName("非法匹配模式同样被拦成 400（不能让脏值悄悄落成 CONTAINS）")
    void illegalMatchModeIsRejected() {
        assertThatThrownBy(() -> service.create(ADMIN,
                new SensitiveWordCreateRequest("alpha", null, "REGEX", true, null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
    }

    @Test
    @DisplayName("归一化后为空（只有零宽字符）的词条被拒，并给出 400 而不是等数据库报 500")
    void blankAfterNormalizationIsRejected() {
        assertThatThrownBy(() -> service.create(ADMIN,
                new SensitiveWordCreateRequest("\u200B\u200B", null, null, true, null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
        verify(wordMapper, never()).insert(any(SensitiveWord.class));
    }

    @Test
    @DisplayName("入库前完成归一化：原文保留、归一化列小写、缺省分类与模式取契约默认值")
    void createNormalizesAndAppliesContractDefaults() {
        service.create(ADMIN, new SensitiveWordCreateRequest(" Ｓｐａｍ ", null, null, true, null));

        ArgumentCaptor<SensitiveWord> captor = ArgumentCaptor.forClass(SensitiveWord.class);
        verify(wordMapper).insert(captor.capture());
        SensitiveWord inserted = captor.getValue();
        assertThat(inserted.getWord()).isEqualTo("Ｓｐａｍ");
        assertThat(inserted.getNormalizedWord()).isEqualTo("spam");
        assertThat(inserted.getCategory()).isEqualTo("OTHER");
        assertThat(inserted.getMatchMode()).isEqualTo("CONTAINS");
        assertThat(inserted.getSource()).isEqualTo("MANUAL");
        assertThat(inserted.getIsActive()).isEqualTo(1);
        assertThat(inserted.getCreatedBy()).isEqualTo(ADMIN);
        assertThat(inserted.getUpdatedBy()).isEqualTo(ADMIN);
    }

    @Test
    @DisplayName("归一化撞唯一键抛 409（预检命中时连 insert 都不发生）")
    void duplicateNormalizedWordIsRejected() {
        when(wordMapper.selectByNormalizedWord("free")).thenReturn(row(7L, "Free", "free", "OTHER", "CONTAINS", 1));

        assertThatThrownBy(() -> service.create(ADMIN,
                new SensitiveWordCreateRequest("FREE", null, null, true, null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.DUPLICATE_RESOURCE));
        verify(wordMapper, never()).insert(any(SensitiveWord.class));
    }

    // ===== 提交后副作用与降级 =====

    @Test
    @DisplayName("新建后：本机快照先应用、再广播版本号")
    void createAppliesSnapshotThenBroadcasts() {
        SensitiveWordServiceImpl wired = newService(
                TestObjectProviders.of(coordinator), TestObjectProviders.of(publisher));
        when(wordMapper.selectById(ROW_ID)).thenReturn(
                row(ROW_ID, "alpha", "alpha", "OTHER", "CONTAINS", 1));

        AdminSensitiveWordItem created = wired.create(ADMIN,
                new SensitiveWordCreateRequest("alpha", null, null, true, null));

        assertThat(created.id()).isEqualTo(ROW_ID);
        verify(coordinator).applySnapshot(any());
        verify(publisher).publishReloadSignal(1L, ModerationAction.SENSITIVE_WORD_CREATE);
    }

    @Test
    @DisplayName("协调器抛异常也不影响已提交的写操作（提交后副作用一律 fail-open）")
    void coordinatorFailureDoesNotBreakTheWrite() {
        SensitiveWordServiceImpl wired = newService(
                TestObjectProviders.of(coordinator), TestObjectProviders.of(publisher));
        when(wordMapper.selectById(ROW_ID)).thenReturn(
                row(ROW_ID, "alpha", "alpha", "OTHER", "CONTAINS", 1));
        when(coordinator.applySnapshot(any())).thenThrow(new IllegalStateException("boom"));

        assertThatCode(() -> wired.create(ADMIN,
                new SensitiveWordCreateRequest("alpha", null, null, true, null)))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("没有协调器/发布器时（lexicon 关闭）写操作照常完成，不 NPE")
    void writeWorksWithoutAnySyncCollaborator() {
        assertThatCode(() -> service.create(ADMIN,
                new SensitiveWordCreateRequest("alpha", null, null, true, null)))
                .doesNotThrowAnyException();
        assertThatCode(() -> service.reload(ADMIN)).doesNotThrowAnyException();
        verify(publisher, never()).publishReloadSignal(anyLong(), anyString());
    }

    @Test
    @DisplayName("手动重载：先本机强制重建，再广播当前数据库版本，并写 SENSITIVE_WORD_RELOAD 审计")
    void reloadForcesLocalRebuildAndBroadcastsCurrentVersion() {
        SensitiveWordServiceImpl wired = newService(
                TestObjectProviders.of(coordinator), TestObjectProviders.of(publisher));
        when(metaMapper.selectVersion()).thenReturn(7L);
        when(metaMapper.selectUpdatedAt()).thenReturn(NOW);

        SensitiveWordLexiconStatusResponse response = wired.reload(ADMIN);

        verify(coordinator).forceSync();
        verify(publisher).publishReloadSignal(7L, ModerationAction.SENSITIVE_WORD_RELOAD);
        verify(logService).record(eq(ADMIN), eq(ModerationAction.SENSITIVE_WORD_RELOAD),
                eq("SENSITIVE_WORD"), eq(0L), anyString());
        assertThat(response.dbVersion()).isEqualTo(7L);
    }

    @Test
    @DisplayName("巡检如实反映 Redis 广播是否真的生效（看发布器实现，不看配置字面值）")
    void statusReportsWhetherRedisSyncIsActuallyActive() {
        when(metaMapper.selectVersion()).thenReturn(5L);
        when(metaMapper.selectUpdatedAt()).thenReturn(NOW);

        SensitiveWordServiceImpl withNoop = newService(TestObjectProviders.empty(),
                TestObjectProviders.of(new NoopSensitiveWordSyncPublisher()));
        assertThat(withNoop.status().redisSyncEnabled()).isFalse();

        SensitiveWordServiceImpl withRedis = newService(TestObjectProviders.empty(),
                TestObjectProviders.of(new RedisSensitiveWordSyncPublisher(
                        mock(StringRedisTemplate.class), new ObjectMapper())));
        assertThat(withRedis.status().redisSyncEnabled()).isTrue();
        assertThat(withRedis.status().dbVersion()).isEqualTo(5L);
    }

    // ===== 批量启停的幂等判定 =====

    @Test
    @DisplayName("批量启停：条件更新影响 0 行时不递增版本、不写审计、不广播")
    void batchStatusWithoutRealFlipsTouchesNothing() {
        when(wordMapper.updateActiveById(any(), anyInt(), any())).thenReturn(0);
        when(metaMapper.selectVersionForUpdate()).thenReturn(11L);

        var response = service.batchStatus(ADMIN,
                new SensitiveWordBatchStatusRequest(List.of(1L, 2L), true, "批量上线"));

        assertThat(response.requested()).isEqualTo(2);
        assertThat(response.updated()).isZero();
        assertThat(response.version()).isEqualTo(11L);
        verify(metaMapper, never()).incrementVersion();
        verify(logService, never()).record(anyLong(), anyString(), anyString(), anyLong(), anyString());
        verify(publisher, never()).publishReloadSignal(anyLong(), anyString());
    }

    // ===== 夹具 =====

    private static SensitiveWord row(long id, String word, String normalized, String category,
                                     String matchMode, int active) {
        SensitiveWord row = new SensitiveWord();
        row.setId(id);
        row.setWord(word);
        row.setNormalizedWord(normalized);
        row.setCategory(category);
        row.setMatchMode(matchMode);
        row.setIsActive(active);
        row.setSource(SensitiveWord.SOURCE_MANUAL);
        row.setCreatedBy(ADMIN);
        row.setUpdatedBy(ADMIN);
        return row;
    }
}
