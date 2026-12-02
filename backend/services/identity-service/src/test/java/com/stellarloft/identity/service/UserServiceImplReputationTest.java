package com.stellarloft.identity.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.stellarloft.common.cache.UserSnapshotCache;
import com.stellarloft.identity.api.ReputationAction;
import com.stellarloft.identity.domain.service.SensitiveContentGuard;
import com.stellarloft.identity.entity.Badge;
import com.stellarloft.identity.entity.ReputationLog;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.entity.UserBadge;
import com.stellarloft.identity.event.BadgeAwardedEvent;
import com.stellarloft.identity.listener.BadgeEvaluationEvent;
import com.stellarloft.identity.map.BadgeMapper;
import com.stellarloft.identity.map.ReputationLogMapper;
import com.stellarloft.identity.map.UserBadgeMapper;
import com.stellarloft.identity.map.UserFollowMapper;
import com.stellarloft.identity.map.UserMapper;
import com.stellarloft.identity.map.UserTechTagMapper;
import com.stellarloft.identity.service.impl.BadgeServiceImpl;
import com.stellarloft.identity.service.impl.UserServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserServiceImplReputationTest {

    @BeforeAll
    static void initEntityMetadata() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, UserBadge.class);
        TableInfoHelper.initTableInfo(assistant, User.class);
    }

    private UserMapper userMapper;
    private ReputationLogMapper reputationLogMapper;
    private BadgeService badgeService;
    private ApplicationEventPublisher eventPublisher;
    private UserSnapshotCache userSnapshotCache;
    private UserServiceImpl userService;

    @BeforeEach
    void setUp() {
        userMapper = mock(UserMapper.class);
        reputationLogMapper = mock(ReputationLogMapper.class);
        badgeService = mock(BadgeService.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        userSnapshotCache = mock(UserSnapshotCache.class);
        userService = new UserServiceImpl(
                userMapper,
                mock(UserTechTagMapper.class),
                mock(UserFollowMapper.class),
                reputationLogMapper,
                badgeService,
                eventPublisher,
                mock(BlockService.class),
                mock(UserTokenService.class),
                userSnapshotCache,
                mock(UserPunishmentExpiryService.class),
                mock(SensitiveContentGuard.class));
    }

    @Test
    void positiveReputationSkipsSelectForUpdateAndPublishesAsyncBadgeEvaluation() {
        when(userMapper.adjustReputation(10L, ReputationAction.POST_LIKED.nominalDelta())).thenReturn(1);

        userService.adjustReputation(10L, ReputationAction.POST_LIKED, "POST", 77L);

        verify(userMapper, never()).selectReputationForUpdate(anyLong());
        verify(userMapper).adjustReputation(10L, 2);
        verify(reputationLogMapper).insert(any(ReputationLog.class));
        verify(badgeService, never()).evaluate(anyLong());
        ArgumentCaptor<BadgeEvaluationEvent> eventCaptor = ArgumentCaptor.forClass(BadgeEvaluationEvent.class);
        verify(eventPublisher).publishEvent(eventCaptor.capture());
        assertThat(eventCaptor.getValue().userId()).isEqualTo(10L);
        verify(userSnapshotCache).evictAfterCommit(10L);
    }

    @Test
    void negativeReputationRetainsSelectForUpdateAndClampsAtZeroWithoutBadgeEval() {
        when(userMapper.selectReputationForUpdate(10L)).thenReturn(1);
        when(userMapper.adjustReputation(10L, -1)).thenReturn(1);

        userService.adjustReputation(10L, ReputationAction.POST_LIKE_CANCELED, "POST", 77L);

        verify(userMapper).selectReputationForUpdate(10L);
        verify(userMapper).adjustReputation(10L, -1);
        ArgumentCaptor<ReputationLog> logCaptor = ArgumentCaptor.forClass(ReputationLog.class);
        verify(reputationLogMapper).insert(logCaptor.capture());
        assertThat(logCaptor.getValue().getDelta()).isEqualTo(-1);
        verify(eventPublisher, never()).publishEvent(any(BadgeEvaluationEvent.class));
        verify(userSnapshotCache).evictAfterCommit(10L);
    }

    @Test
    void badgeEvaluateBatchesLookupsAndGrantsInsideTransactionTemplate() {
        BadgeMapper badgeMapper = mock(BadgeMapper.class);
        UserBadgeMapper userBadgeMapper = mock(UserBadgeMapper.class);
        ApplicationEventPublisher badgePublisher = mock(ApplicationEventPublisher.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        BadgeServiceImpl realBadgeService = new BadgeServiceImpl(
                badgeMapper, userBadgeMapper, userMapper, mock(BlockService.class),
                badgePublisher, new TransactionTemplate(txManager),
                mock(com.stellarloft.moderation.api.AuditRecorder.class));

        User user = new User();
        user.setId(10L);
        user.setPostCount(1);
        user.setQuestionCount(0);
        user.setAnswerCount(0);
        user.setFollowerCount(0);
        user.setReputation(500);
        when(userMapper.selectById(10L)).thenReturn(user);

        Badge b1 = new Badge();
        b1.setId(1L);
        b1.setCode("FIRST_POST");
        b1.setName("First Post");
        Badge b2 = new Badge();
        b2.setId(7L);
        b2.setCode("REPUTATION_500");
        b2.setName("Rep 500");
        when(badgeMapper.selectList(any())).thenReturn(List.of(b1, b2));

        UserBadge alreadyOwned = new UserBadge();
        alreadyOwned.setUserId(10L);
        alreadyOwned.setBadgeId(1L);
        when(userBadgeMapper.selectList(any())).thenReturn(List.of(alreadyOwned));

        realBadgeService.evaluate(10L);

        verify(badgeMapper, org.mockito.Mockito.times(1)).selectList(any());
        verify(userBadgeMapper, org.mockito.Mockito.times(1)).insert(any(UserBadge.class));
        ArgumentCaptor<BadgeAwardedEvent> awardedCaptor = ArgumentCaptor.forClass(BadgeAwardedEvent.class);
        verify(badgePublisher, org.mockito.Mockito.times(1)).publishEvent(awardedCaptor.capture());
        assertThat(awardedCaptor.getValue().badgeCode()).isEqualTo("REPUTATION_500");
        verify(txManager, org.mockito.Mockito.times(1)).commit(any());
    }
}
