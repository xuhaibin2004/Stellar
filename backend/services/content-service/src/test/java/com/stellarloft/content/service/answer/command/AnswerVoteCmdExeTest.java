package com.stellarloft.content.service.answer.command;

import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.domain.vo.VoteDirection;
import com.stellarloft.content.domain.vo.VoteTally;
import com.stellarloft.content.gateway.AnswerVoteGateway;
import com.stellarloft.content.service.AnswerService;
import com.stellarloft.content.service.QuestionService;
import com.stellarloft.content.support.ContentBlockGuard;
import com.stellarloft.content.vo.AnswerRef;
import com.stellarloft.content.vo.AnswerVoteResponse;
import com.stellarloft.content.vo.QuestionRef;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AnswerVoteCmdExeTest {

    private AnswerVoteGateway gateway;
    private PlatformTransactionManager txManager;
    private AnswerVoteCmdExe service;

    @BeforeEach
    void setUp() {
        gateway = mock(AnswerVoteGateway.class);
        AnswerService answerService = mock(AnswerService.class);
        QuestionService questionService = mock(QuestionService.class);
        UserFacade userFacade = mock(UserFacade.class);
        txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any(TransactionDefinition.class)))
                .thenReturn(new SimpleTransactionStatus());
        service = new AnswerVoteCmdExe(
                gateway,
                answerService,
                questionService,
                userFacade,
                mock(ApplicationEventPublisher.class),
                txManager,
                mock(ContentBlockGuard.class));

        when(answerService.voteRef(100L))
                .thenReturn(new AnswerRef(100L, 200L, 8L, "summary", "PUBLISHED"));
        when(questionService.requirePublishedRef(200L))
                .thenReturn(new QuestionRef(200L, 9L, "title", false));
        when(gateway.cast(100L, 7L, VoteDirection.UP)).thenReturn(Optional.of(VoteDirection.DOWN));
        when(gateway.tally(100L)).thenReturn(new VoteTally(2, 1));
    }

    @Test
    void usesReadCommittedTransaction() {
        AnswerVoteResponse response = service.execute(AnswerVoteCmd.upvote(100L, 7L));

        assertThat(response.myVote()).isEqualTo("UP");
        ArgumentCaptor<TransactionDefinition> captor = ArgumentCaptor.forClass(TransactionDefinition.class);
        verify(txManager).getTransaction(captor.capture());
        assertThat(captor.getValue().getIsolationLevel())
                .isEqualTo(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Test
    void retriesTransientDeadlock() {
        when(txManager.getTransaction(any(TransactionDefinition.class)))
                .thenThrow(new CannotAcquireLockException("deadlock"))
                .thenReturn(new SimpleTransactionStatus());

        AnswerVoteResponse response = service.execute(AnswerVoteCmd.upvote(100L, 7L));

        assertThat(response.myVote()).isEqualTo("UP");
        verify(txManager, times(2)).getTransaction(any(TransactionDefinition.class));
    }
}
