package com.stellarloft.content.service.impl;

import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.event.MentionEvent;
import com.stellarloft.identity.api.BlockPair;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MentionServiceImplTest {

    private UserFacade userFacade;
    private ApplicationEventPublisher publisher;
    private MentionServiceImpl service;

    @BeforeEach
    void setUp() {
        userFacade = mock(UserFacade.class);
        publisher = mock(ApplicationEventPublisher.class);
        service = new MentionServiceImpl(userFacade, publisher);
        when(userFacade.findActiveUserIdsByUsernames(any())).thenReturn(Map.of(
                "alice", 20L, "bob", 30L, "actor", 10L));
        when(userFacade.findBlockedPairs(any())).thenReturn(Set.of());
    }

    @ParameterizedTest
    @CsvSource({
            // recipientBlocksActor, actorBlocksRecipient, aliceVisible, bobVisible
            // 双向拦截：任一方向存在拉黑，该接收者都不产生 MentionEvent
            "false,false,true,true",
            "true,false,false,true",
            "false,true,false,true",
            "true,true,false,true"
    })
    void handlesFourBlockRelationships(boolean recipientBlocksActor, boolean actorBlocksRecipient,
                                       boolean aliceVisible, boolean bobVisible) {
        Set<BlockPair> blocks = new java.util.HashSet<>();
        if (recipientBlocksActor) {
            blocks.add(new BlockPair(20L, 10L));
        }
        if (actorBlocksRecipient) {
            blocks.add(new BlockPair(10L, 20L));
        }
        when(userFacade.findBlockedPairs(any())).thenReturn(blocks);

        service.onPostPublished(1L, 10L, "Title", "@alice @bob");

        MentionEvent event = publishedEvent();
        List<Long> expected = new java.util.ArrayList<>();
        if (aliceVisible) {
            expected.add(20L);
        }
        if (bobVisible) {
            expected.add(30L);
        }
        assertThat(event.mentionedUserIds()).containsExactlyElementsOf(expected);
    }

    @Test
    void resolvesAndChecksAllRecipientsInOneBatch() {
        service.onPostPublished(1L, 10L, "Title", "@alice @bob @alice @actor @missing");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<String>> usernames = ArgumentCaptor.forClass(Collection.class);
        verify(userFacade).findActiveUserIdsByUsernames(usernames.capture());
        assertThat(usernames.getValue()).containsExactly("alice", "bob", "actor", "missing");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<BlockPair>> pairs = ArgumentCaptor.forClass(Collection.class);
        verify(userFacade).findBlockedPairs(pairs.capture());
        // 双向提交：每个接收者两个方向都要查，否则「作者拉黑了 @ 对象」会漏掉
        assertThat(pairs.getValue()).containsExactlyInAnyOrder(
                new BlockPair(20L, 10L), new BlockPair(10L, 20L),
                new BlockPair(30L, 10L), new BlockPair(10L, 30L));
        assertThat(publishedEvent().mentionedUserIds()).containsExactly(20L, 30L);
    }

    @Test
    void excludesActorAndPrimaryRecipientBeforeBlockQuery() {
        service.onCommentCreated(1L, 2L, 10L, "Title", "@actor @alice @bob", 20L);

        assertThat(publishedEvent().mentionedUserIds()).containsExactly(30L);
        verify(userFacade).findBlockedPairs(List.of(
                new BlockPair(30L, 10L), new BlockPair(10L, 30L)));
    }

    @Test
    void blockLookupFailureStillPublishesContentEvent() {
        when(userFacade.findBlockedPairs(any())).thenThrow(new RuntimeException("identity unavailable"));

        assertThatCode(() -> service.onPostPublished(1L, 10L, "Title", "@alice @bob"))
                .doesNotThrowAnyException();

        assertThat(publishedEvent().mentionedUserIds()).containsExactly(20L, 30L);
    }

    @Test
    void userLookupFailureDoesNotFailContentOperation() {
        when(userFacade.findActiveUserIdsByUsernames(any())).thenThrow(new RuntimeException("identity unavailable"));

        assertThatCode(() -> service.onPostPublished(1L, 10L, "Title", "@alice"))
                .doesNotThrowAnyException();

        verify(userFacade, never()).findBlockedPairs(any());
        verifyNoInteractions(publisher);
    }

    @Test
    void mapsAllSixContentTargetsIncludingBothCommentIds() {
        service.onPostPublished(1L, 10L, "Post", "@alice");
        service.onQuestionPublished(2L, 10L, "Question", "@alice");
        service.onAnswerPublished(2L, 3L, 10L, "Question", "@alice", null);
        service.onCommentCreated(1L, 4L, 10L, "Post", "@alice", null);
        service.onAnswerCommentCreated(2L, 3L, 5L, 10L, "Question", "@alice", null);
        service.onQuestionCommentCreated(2L, 6L, 10L, "Question", "@alice", null);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<MentionEvent> events = ArgumentCaptor.forClass(MentionEvent.class);
        verify(publisher, times(6)).publishEvent(events.capture());
        assertThat(events.getAllValues()).extracting(MentionEvent::targetType).containsExactly(
                "POST", "QUESTION", "ANSWER", "COMMENT", "ANSWER_COMMENT", "QUESTION_COMMENT");
        assertThat(events.getAllValues().get(4)).satisfies(event -> {
            assertThat(event.questionId()).isEqualTo(2L);
            assertThat(event.answerId()).isEqualTo(3L);
            assertThat(event.answerCommentId()).isEqualTo(5L);
            assertThat(event.questionCommentId()).isNull();
        });
        assertThat(events.getAllValues().get(5)).satisfies(event -> {
            assertThat(event.questionId()).isEqualTo(2L);
            assertThat(event.answerId()).isNull();
            assertThat(event.commentId()).isNull();
            assertThat(event.answerCommentId()).isNull();
            assertThat(event.questionCommentId()).isEqualTo(6L);
        });
    }

    @Test
    void markdownMentionsInsideCodeAreIgnored() {
        service.onPostPublished(1L, 10L, "Title", "`@alice` @bob");

        assertThat(publishedEvent().mentionedUserIds()).containsExactly(30L);
    }

    private MentionEvent publishedEvent() {
        ArgumentCaptor<MentionEvent> captor = ArgumentCaptor.forClass(MentionEvent.class);
        verify(publisher).publishEvent(captor.capture());
        return captor.getValue();
    }
}
