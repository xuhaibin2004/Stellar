package com.stellarloft.notification.service;

import com.stellarloft.notification.converter.NotificationDigestConverter;
import com.stellarloft.notification.domain.service.DigestAggregator;
import com.stellarloft.notification.domain.service.DigestGroup;
import com.stellarloft.notification.entity.Notification;
import com.stellarloft.notification.entity.NotificationDigest;
import com.stellarloft.notification.entity.NotificationDigestItem;
import com.stellarloft.notification.map.NotificationDigestItemMapper;
import com.stellarloft.notification.map.NotificationDigestMapper;
import com.stellarloft.notification.map.NotificationDigestSettingMapper;
import com.stellarloft.notification.service.impl.NotificationDigestServiceImpl;
import com.stellarloft.notification.support.DigestGroupRow;
import com.stellarloft.notification.vo.NotificationDigestItemResponse;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationDigestServiceImplTest {

    @Test
    void latestSampleCommentIdsFlowThroughAggregationEntityAndResponse() {
        LocalDateTime now = LocalDateTime.of(2026, 11, 26, 10, 0);
        DigestGroupRow older = row(Notification.TYPE_COMMENT_POST, "old", now.minusHours(1));
        older.setCommentId(11L);
        DigestGroupRow latest = row(Notification.TYPE_ANSWER_COMMENT, "latest", now.minusMinutes(5));
        latest.setQuestionId(22L);
        latest.setAnswerId(33L);
        latest.setAnswerCommentId(44L);

        List<DigestGroup> groups = DigestAggregator.merge(List.of(older, latest));
        assertThat(groups).hasSize(1);
        DigestGroup group = groups.get(0);
        assertThat(group.itemCount()).isEqualTo(2);
        assertThat(group.sampleContent()).isEqualTo("latest");
        assertThat(group.answerCommentId()).isEqualTo(44L);
        assertThat(group.questionCommentId()).isNull();
        assertThat(group.commentId()).isNull();

        NotificationDigestItem item = new NotificationDigestItem();
        item.setGroupKey(group.groupKey().name());
        item.setItemCount(group.itemCount());
        item.setQuestionId(group.questionId());
        item.setAnswerId(group.answerId());
        item.setAnswerCommentId(group.answerCommentId());
        item.setQuestionCommentId(group.questionCommentId());
        NotificationDigestItemResponse response = NotificationDigestConverter.toItem(item);
        assertThat(response.answerCommentId()).isEqualTo(44L);
        assertThat(response.questionCommentId()).isNull();
        assertThat(response.targetPath()).isEqualTo("/questions/22?answerComment=44#answer-33");
    }

    @Test
    void servicePersistsLatestSampleCommentIds() {
        NotificationDigestSettingMapper settingMapper = mock(NotificationDigestSettingMapper.class);
        NotificationDigestMapper digestMapper = mock(NotificationDigestMapper.class);
        NotificationDigestItemMapper itemMapper = mock(NotificationDigestItemMapper.class);
        NotificationService notificationService = mock(NotificationService.class);
        NotificationDigestServiceImpl service = new NotificationDigestServiceImpl(settingMapper, digestMapper,
                itemMapper, notificationService, mock(ApplicationEventPublisher.class));
        LocalDateTime now = LocalDateTime.of(2026, 11, 26, 10, 0);
        DigestGroupRow row = row(Notification.TYPE_COMMENT_QUESTION, "question comment", now.minusMinutes(1));
        row.setQuestionId(22L);
        row.setQuestionCommentId(55L);
        when(digestMapper.aggregateGroups(1L, now.minusDays(1), now)).thenReturn(List.of(row));
        when(digestMapper.countActors(1L, now.minusDays(1), now)).thenReturn(1L);
        doAnswer(inv -> {
            NotificationDigest digest = inv.getArgument(0);
            digest.setId(100L);
            return 1;
        }).when(digestMapper).insert(any(NotificationDigest.class));
        NotificationDigest saved = new NotificationDigest();
        saved.setId(100L);
        saved.setUserId(1L);
        saved.setFrequency("DAILY");
        saved.setPeriodStart(now.minusDays(1));
        saved.setPeriodEnd(now);
        saved.setNotificationCount(1);
        saved.setActorCount(1);
        saved.setGroupCount(1);
        when(digestMapper.selectById(100L)).thenReturn(saved);

        assertThat(service.generateNow(1L, now).created()).isTrue();

        ArgumentCaptor<NotificationDigestItem> item = ArgumentCaptor.forClass(NotificationDigestItem.class);
        verify(itemMapper).insert(item.capture());
        assertThat(item.getValue().getQuestionCommentId()).isEqualTo(55L);
        assertThat(item.getValue().getAnswerCommentId()).isNull();
    }

    private static DigestGroupRow row(String type, String content, LocalDateTime latestAt) {
        DigestGroupRow row = new DigestGroupRow();
        row.setType(type);
        row.setItemCount(1);
        row.setActorId(2L);
        row.setContent(content);
        row.setLatestAt(latestAt);
        return row;
    }
}
