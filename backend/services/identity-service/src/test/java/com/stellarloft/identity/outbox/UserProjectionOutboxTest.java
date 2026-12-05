package com.stellarloft.identity.outbox;

import com.stellarloft.common.outbox.OutboxWriter;
import com.stellarloft.identity.api.UserProfileSyncedEvent;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.map.UserMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 用户投影 Outbox 载荷回归。
 *
 * <p>三条红线：<b>不含任何隐私字段</b>（邮箱 / 手机号 / 密码哈希）、
 * {@code version} 在同一进程内严格单调（乱序兜底的前提），
 * 以及 {@code version} 以数据库时钟为基准（多实例不因 JVM 时钟偏差倒挂）。
 */
class UserProjectionOutboxTest {

    private final OutboxWriter outboxWriter = mock(OutboxWriter.class);
    private final UserMapper userMapper = mock(UserMapper.class);
    private final UserProjectionOutbox outbox = new UserProjectionOutbox(outboxWriter, userMapper);

    @BeforeEach
    void setUp() {
        // 固定 DB 时钟：同一毫秒内的连续两次 sync 只能靠本地自增拉开
        when(userMapper.selectCurrentTimestamp())
                .thenReturn(LocalDateTime.of(2026, 12, 4, 12, 0, 0, 123_000_000));
    }

    @Test
    void payloadCarriesOnlyVisibilityFields() {
        User user = new User();
        user.setId(7L);
        user.setUsername("alice");
        user.setNickname("小艾");
        user.setAvatarUrl("/uploads/avatars/a.png");
        user.setRole("USER");
        user.setStatus("BANNED");
        user.setEmail("alice@example.com");
        user.setPhone("13800000000");
        user.setPasswordHash("$2a$10$secret");
        user.setDeleted(0);

        outbox.sync(user);

        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(outboxWriter).append(eq("identity"), eq("USER_PROJECTION_SYNC"),
                eq("UserProfileSynced"), eq("user:7"), captor.capture());
        UserProfileSyncedEvent event = (UserProfileSyncedEvent) captor.getValue();
        assertThat(event.userId()).isEqualTo(7L);
        assertThat(event.username()).isEqualTo("alice");
        assertThat(event.status()).isEqualTo("BANNED");
        assertThat(event.deleted()).isFalse();
        // 事件结构里没有 email / phone / passwordHash 字段本身就是最强约束；
        // 这里再显式断言一次，防止未来有人「顺手」加字段
        assertThat(UserProfileSyncedEvent.class.getRecordComponents())
                .extracting(java.lang.reflect.RecordComponent::getName)
                .containsExactly("userId", "username", "nickname", "avatarUrl", "role", "status",
                        "deleted", "version");
    }

    @Test
    void versionIsStrictlyIncreasing() {
        User user = new User();
        user.setId(7L);
        user.setUsername("alice");
        user.setStatus("ACTIVE");

        outbox.sync(user);
        outbox.sync(user);

        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(outboxWriter, times(2)).append(eq("identity"), eq("USER_PROJECTION_SYNC"),
                eq("UserProfileSynced"), eq("user:7"), captor.capture());
        UserProfileSyncedEvent first = (UserProfileSyncedEvent) captor.getAllValues().get(0);
        UserProfileSyncedEvent second = (UserProfileSyncedEvent) captor.getAllValues().get(1);
        assertThat(second.version()).isGreaterThan(first.version());
    }

    @Test
    @DisplayName("version 以 DB 时钟为基准，不再依赖各实例的 JVM 时钟")
    void versionTracksDatabaseClock() {
        LocalDateTime dbNow = LocalDateTime.of(2030, 1, 1, 0, 0, 0, 500_000_000);
        when(userMapper.selectCurrentTimestamp()).thenReturn(dbNow);
        long expectedFloor = dbNow.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();

        User user = new User();
        user.setId(8L);
        user.setUsername("bob");
        user.setStatus("ACTIVE");

        outbox.sync(user);

        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(outboxWriter).append(eq("identity"), eq("USER_PROJECTION_SYNC"),
                eq("UserProfileSynced"), eq("user:8"), captor.capture());
        assertThat(((UserProfileSyncedEvent) captor.getValue()).version())
                .as("DB 时钟前进后 version 必须跟上，否则 content 侧 version < 条件会丢弃新状态")
                .isGreaterThanOrEqualTo(expectedFloor);
    }

    @Test
    void deletedSnapshotMarksDisabledAndDeleted() {
        outbox.syncDeleted(9L, "deleted_9", "已注销用户");

        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(outboxWriter).append(eq("identity"), eq("USER_PROJECTION_SYNC"),
                eq("UserProfileSynced"), eq("user:9"), captor.capture());
        UserProfileSyncedEvent event = (UserProfileSyncedEvent) captor.getValue();
        assertThat(event.deleted()).isTrue();
        assertThat(event.status()).isEqualTo(User.STATUS_DISABLED);
        assertThat(event.username()).isEqualTo("deleted_9");
    }
}
