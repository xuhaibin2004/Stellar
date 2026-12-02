package com.stellarloft.governance.service.impl;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.incrementer.DefaultIdentifierGenerator;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.common.cache.InMemoryCacheStore;
import com.stellarloft.common.cache.JsonCache;
import com.stellarloft.governance.client.UserFacade;
import com.stellarloft.governance.entity.Announcement;
import com.stellarloft.governance.event.AnnouncementPopupEvent;
import com.stellarloft.governance.map.AnnouncementMapper;
import com.stellarloft.governance.map.AnnouncementReadMapper;
import com.stellarloft.governance.map.ModerationLogMapper;
import com.stellarloft.governance.service.AnnouncementService;
import com.stellarloft.governance.service.ModerationLogService;
import com.stellarloft.governance.vo.AnnouncementListItem;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.ExecutorType;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mybatis.spring.MyBatisExceptionTranslator;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 公告定时发布 / 已读记录 / 强制弹窗的 <b>真实 SQL</b> 验证
 * （H2 {@code MODE=MySQL} + 真实 MyBatis-Plus，与生产同口径）。
 *
 * <p>重点验证 Mockito 覆盖不了的语义：{@code publishDueById} 的条件更新
 * {@code WHERE status='SCHEDULED' AND scheduled_publish_at <= now} 在并发下选出<b>唯一赢家</b>
 * （双线程同抢只影响 1 行，审计与弹窗事件只发生一次）；游标扫描 {@code id > afterId} 按序推进；
 * 弹窗查询排除已确认 / 过期 / 非发布行；已读 / 确认的幂等与 COALESCE 保留最早确认时间；
 * 注销清理只删目标用户；公开列表对排期 / 草稿行不可见。
 *
 * <p>建表 = {@code V6__init_review_announcement_admin.sql} 的 t_announcement <b>CREATE TABLE 逐字</b>
 * （含 {@code ON UPDATE CURRENT_TIMESTAMP} 与列注释——H2 2.3.232 MODE=MySQL 可解析并生效；
 * 仅去掉 idx_status_pinned_time 的索引级 {@code COMMENT '...'} 子句——H2 不解析索引级注释），
 * 随后<b>逐字执行 {@code V50__announcement_schedule_read_popup.sql} 的全部语句</b>：
 * 兼做迁移 DDL 在 H2 MODE=MySQL 下的语法回归。迁移 SQL 改动时必须同步更新
 * {@link #V50_ANNOUNCEMENT_STATEMENTS}。
 */
class AnnouncementSqlTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 29, 12, 0);
    private static final LocalDateTime SCHEDULED_AT = NOW.minusMinutes(10);

    /** V50__announcement_schedule_read_popup.sql 中 t_announcement / t_announcement_read 语句的逐字副本（去掉注释与分号） */
    private static final String[] V50_ANNOUNCEMENT_STATEMENTS = {
            "ALTER TABLE t_announcement\n"
                    + "    ADD COLUMN scheduled_publish_at DATETIME NULL COMMENT '定时发布时间；仅 status=SCHEDULED 时非空' AFTER published_at",
            "ALTER TABLE t_announcement\n"
                    + "    ADD COLUMN force_popup TINYINT NOT NULL DEFAULT 0 COMMENT '是否对在线/新登录用户强制弹窗：0 否 / 1 是' AFTER is_pinned",
            "ALTER TABLE t_announcement\n"
                    + "    ADD COLUMN popup_expires_at DATETIME NULL COMMENT '强制弹窗有效截止时间；NULL 表示发布期内持续对未确认用户生效' AFTER force_popup",
            "ALTER TABLE t_announcement\n"
                    + "    MODIFY COLUMN status VARCHAR(16) NOT NULL DEFAULT 'DRAFT'\n"
                    + "        COMMENT 'DRAFT / SCHEDULED / PUBLISHED / ARCHIVED'",
            "ALTER TABLE t_announcement\n"
                    + "    ADD INDEX idx_ann_status_scheduled (status, scheduled_publish_at)",
            "ALTER TABLE t_announcement\n"
                    + "    ADD INDEX idx_ann_popup (status, force_popup, deleted, popup_expires_at, is_pinned, published_at)",
            "CREATE TABLE t_announcement_read\n"
                    + "(\n"
                    + "    id              BIGINT   NOT NULL COMMENT '雪花 ID',\n"
                    + "    announcement_id BIGINT   NOT NULL COMMENT '公告 ID（t_announcement.id）',\n"
                    + "    user_id         BIGINT   NOT NULL COMMENT '用户 ID',\n"
                    + "    read_at         DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '首次阅读时间',\n"
                    + "    acknowledged_at DATETIME NULL COMMENT '强制弹窗确认时间（未弹窗确认时为 NULL）',\n"
                    + "    PRIMARY KEY (id),\n"
                    + "    UNIQUE KEY uk_ann_user (announcement_id, user_id),\n"
                    + "    KEY idx_user_read (user_id, read_at),\n"
                    + "    KEY idx_ann_ack (announcement_id, acknowledged_at)\n"
                    + ") ENGINE = InnoDB\n"
                    + "  DEFAULT CHARSET = utf8mb4\n"
                    + "  COLLATE = utf8mb4_0900_ai_ci COMMENT ='公告用户已读与弹窗确认记录'"};

    private JdbcTemplate jdbc;
    private AnnouncementMapper announcementMapper;
    private AnnouncementService service;
    private TransactionTemplate transactionTemplate;
    private ApplicationEventPublisher eventPublisher;

    @BeforeEach
    void setUp() {
        DataSource dataSource = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:announcement_" + UUID.randomUUID()
                        + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa", "");
        jdbc = new JdbcTemplate(dataSource);
        createSchema();

        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setEnvironment(new Environment(
                "h2", new SpringManagedTransactionFactory(), dataSource));
        configuration.setMapUnderscoreToCamelCase(true);
        // 手工装配（非 Spring 容器）必须显式补上雪花 ID 生成器（MP insert 的 @TableId 要用）
        GlobalConfig globalConfig = GlobalConfigUtils.defaults();
        globalConfig.setIdentifierGenerator(new DefaultIdentifierGenerator());
        GlobalConfigUtils.setGlobalConfig(configuration, globalConfig);
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.H2));
        configuration.addInterceptor(interceptor);
        configuration.addMapper(AnnouncementMapper.class);
        configuration.addMapper(AnnouncementReadMapper.class);
        configuration.addMapper(ModerationLogMapper.class);
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);
        // SqlSessionTemplate + SpringManagedTransactionFactory：mapper 调用随 TransactionTemplate 入短事务
        SqlSessionTemplate session = new SqlSessionTemplate(factory, ExecutorType.SIMPLE,
                new MyBatisExceptionTranslator(dataSource, true));
        announcementMapper = session.getMapper(AnnouncementMapper.class);

        UserFacade userFacade = mock(UserFacade.class);
        when(userFacade.findBriefs(any())).thenReturn(Map.of());
        Clock clock = Clock.fixed(NOW.atZone(SHANGHAI).toInstant(), SHANGHAI);
        // 真实审计实现：赢家路径的 ANNOUNCEMENT_AUTO_PUBLISH 行真实落库
        ModerationLogService moderationLogService = new ModerationLogServiceImpl(
                session.getMapper(ModerationLogMapper.class), userFacade, clock);
        eventPublisher = mock(ApplicationEventPublisher.class);
        JsonCache cache = new JsonCache(
                new ObjectMapper().registerModule(new JavaTimeModule()),
                new InMemoryCacheStore());
        transactionTemplate = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        service = new AnnouncementServiceImpl(announcementMapper, session.getMapper(AnnouncementReadMapper.class),
                moderationLogService, userFacade, cache, eventPublisher, clock);
    }

    private void createSchema() {
        // 审计表（赢家路径真实落库用；列集与 ModerationLogServiceImplSqlTest 的 V5+V34 口径一致）
        jdbc.execute("CREATE TABLE t_moderation_log ("
                + "id BIGINT NOT NULL,"
                + "operator_id BIGINT NOT NULL,"
                + "action VARCHAR(32) NOT NULL,"
                + "target_type VARCHAR(16) NOT NULL,"
                + "target_id BIGINT NOT NULL,"
                + "detail VARCHAR(500) NULL,"
                + "status VARCHAR(16) NOT NULL DEFAULT 'SUCCESS',"
                + "error VARCHAR(255) NULL,"
                + "created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,"
                + "PRIMARY KEY (id))");
        // V6__init_review_announcement_admin.sql 的 t_announcement CREATE TABLE 逐字（含 ON UPDATE
        // CURRENT_TIMESTAMP 与列注释；仅去掉 idx_status_pinned_time 的索引级 COMMENT 子句：
        // H2 2.3.232 MODE=MySQL 不解析索引级注释）
        jdbc.execute("CREATE TABLE t_announcement\n"
                + "(\n"
                + "    id           BIGINT       NOT NULL COMMENT '雪花 ID',\n"
                + "    title        VARCHAR(120) NOT NULL COMMENT '标题',\n"
                + "    summary      VARCHAR(300) NOT NULL DEFAULT '' COMMENT '列表摘要，服务端从 Markdown 生成（复用 MarkdownSummary）',\n"
                + "    content_md   MEDIUMTEXT   NOT NULL COMMENT 'Markdown 原文（不存 HTML）',\n"
                + "    level        VARCHAR(16)  NOT NULL DEFAULT 'NORMAL' COMMENT 'NORMAL / IMPORTANT（前台横幅强调）',\n"
                + "    status       VARCHAR(16)  NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT / PUBLISHED / ARCHIVED',\n"
                + "    is_pinned    TINYINT      NOT NULL DEFAULT 0 COMMENT '1 时优先展示（横幅与列表首位）',\n"
                + "    published_at DATETIME     NULL COMMENT '发布时间；草稿为 NULL，归档保留原值',\n"
                + "    created_by   BIGINT       NOT NULL COMMENT '创建人（ADMIN）用户 ID',\n"
                + "    created_at   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',\n"
                + "    updated_at   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',\n"
                + "    deleted      TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 否 / 1 是',\n"
                + "    PRIMARY KEY (id),\n"
                + "    KEY idx_status_pinned_time (status, is_pinned, published_at),\n"
                + "    KEY idx_created_by (created_by)\n"
                + ") ENGINE = InnoDB\n"
                + "  DEFAULT CHARSET = utf8mb4\n"
                + "  COLLATE = utf8mb4_0900_ai_ci COMMENT ='站内公告'");
        for (String sql : V50_ANNOUNCEMENT_STATEMENTS) {
            jdbc.execute(sql);
        }
    }

    /** 公告种子：forcePopup=1 时 level 强制 IMPORTANT（服务层口径），publishedAt 为 NULL 时传 null */
    private void seedAnnouncement(long id, String status, int isPinned, boolean forcePopup,
                                  LocalDateTime publishedAt, LocalDateTime popupExpiresAt,
                                  LocalDateTime scheduledPublishAt) {
        jdbc.update("INSERT INTO t_announcement (id, title, summary, content_md, level, status, is_pinned, "
                        + "published_at, created_by, force_popup, popup_expires_at, scheduled_publish_at) "
                        + "VALUES (?, ?, '', '正文', ?, ?, ?, ?, 9, ?, ?, ?)",
                id, "公告 " + id, forcePopup ? "IMPORTANT" : "NORMAL", status, isPinned,
                publishedAt, forcePopup ? 1 : 0, popupExpiresAt, scheduledPublishAt);
    }

    private void seedPublishedPopup(long id, int isPinned, LocalDateTime publishedAt,
                                    LocalDateTime popupExpiresAt) {
        seedAnnouncement(id, "PUBLISHED", isPinned, true, publishedAt, popupExpiresAt, null);
    }

    private void seedRead(long id, long announcementId, long userId, LocalDateTime acknowledgedAt) {
        jdbc.update("INSERT INTO t_announcement_read (id, announcement_id, user_id, read_at, acknowledged_at) "
                        + "VALUES (?, ?, ?, ?, ?)",
                id, announcementId, userId, acknowledgedAt, acknowledgedAt);
    }

    @Test
    void dualThreadPublishDueElectsSingleWinner() throws Exception {
        seedAnnouncement(1L, "SCHEDULED", 0, true, null, null, SCHEDULED_AT);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Boolean>> futures = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                futures.add(pool.submit(() ->
                        transactionTemplate.execute(tx -> service.publishDueById(1L, NOW))));
            }
            List<Boolean> results = new ArrayList<>();
            for (Future<Boolean> future : futures) {
                results.add(future.get(5, TimeUnit.SECONDS));
            }
            assertThat(results).containsExactlyInAnyOrder(true, false);
        } finally {
            pool.shutdownNow();
        }

        // 唯一赢家已发布；输家的条件更新影响 0 行
        assertThat(jdbc.queryForObject("SELECT status FROM t_announcement WHERE id = 1", String.class))
                .isEqualTo("PUBLISHED");
        assertThat(jdbc.queryForObject("SELECT published_at FROM t_announcement WHERE id = 1",
                LocalDateTime.class)).isEqualTo(NOW);
        assertThat(jdbc.queryForObject("SELECT scheduled_publish_at FROM t_announcement WHERE id = 1",
                LocalDateTime.class)).isNull();
        // 审计与弹窗事件只发生一次，且操作人为系统约定 ID 0
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM t_moderation_log", Long.class)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT operator_id FROM t_moderation_log", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT action FROM t_moderation_log", String.class))
                .isEqualTo("ANNOUNCEMENT_AUTO_PUBLISH");
        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher, times(1)).publishEvent(events.capture());
        assertThat(events.getValue()).isInstanceOf(AnnouncementPopupEvent.class);
    }

    @Test
    void selectDueScheduledCursorsInIdOrder() {
        seedAnnouncement(1L, "SCHEDULED", 0, false, null, null, SCHEDULED_AT);
        seedAnnouncement(2L, "SCHEDULED", 0, false, null, null, SCHEDULED_AT);
        seedAnnouncement(3L, "SCHEDULED", 0, false, null, null, SCHEDULED_AT);
        // 未到点的排期行不进扫描结果
        seedAnnouncement(4L, "SCHEDULED", 0, false, null, null, NOW.plusHours(1));
        seedAnnouncement(5L, "PUBLISHED", 0, false, NOW.minusDays(1), null, null);

        List<Announcement> fromStart = announcementMapper.selectDueScheduled(NOW, 0L, 10);
        assertThat(fromStart).extracting(Announcement::getId).containsExactly(1L, 2L, 3L);

        // 游标推进：afterId=1 之后按 id 升序返回剩余到期行
        List<Announcement> afterFirst = announcementMapper.selectDueScheduled(NOW, 1L, 10);
        assertThat(afterFirst).extracting(Announcement::getId).containsExactly(2L, 3L);
    }

    @Test
    void pendingPopupsExcludesAcknowledgedExpiredAndScheduled() {
        seedPublishedPopup(1L, 0, NOW.minusHours(2), null);
        // 弹窗窗口已过期 → 不再拉取
        seedPublishedPopup(2L, 0, NOW.minusHours(2), NOW.minusHours(1));
        seedPublishedPopup(3L, 0, NOW.minusMinutes(30), null);
        // 排期中未发布 → 不拉取
        seedAnnouncement(4L, "SCHEDULED", 0, true, null, null, NOW.plusHours(1));
        // 置顶优先（published_at 更早也排在前面）
        seedPublishedPopup(5L, 1, NOW.minusHours(3), null);
        // force_popup=0 的普通公告 → 不拉取
        seedAnnouncement(6L, "PUBLISHED", 0, false, NOW.minusHours(1), null, null);
        // 用户 7 已确认公告 3 → 对 7 隐藏，对 8 仍然可见
        seedRead(100L, 3L, 7L, NOW.minusMinutes(10));

        List<Announcement> forUser7 = announcementMapper.selectPendingPopups(NOW, 7L, 5);
        assertThat(forUser7).extracting(Announcement::getId).containsExactly(5L, 1L);

        List<Announcement> forUser8 = announcementMapper.selectPendingPopups(NOW, 8L, 5);
        assertThat(forUser8).extracting(Announcement::getId).containsExactly(5L, 3L, 1L);
    }

    @Test
    void markReadAndAcknowledgeAreIdempotent() {
        seedPublishedPopup(1L, 0, NOW.minusDays(1), null);

        service.markRead(7L, 1L);
        service.markRead(7L, 1L);
        // 唯一键幂等：重复已读只有一行，确认时间仍为空
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM t_announcement_read WHERE announcement_id = 1 AND user_id = 7",
                Long.class)).isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "SELECT acknowledged_at FROM t_announcement_read WHERE announcement_id = 1 AND user_id = 7",
                LocalDateTime.class)).isNull();

        service.acknowledge(7L, 1L);
        assertThat(jdbc.queryForObject(
                "SELECT acknowledged_at FROM t_announcement_read WHERE announcement_id = 1 AND user_id = 7",
                LocalDateTime.class)).isEqualTo(NOW);

        // 预设更早的确认时间：重复确认经 COALESCE 保留最早值，不被覆盖
        seedRead(200L, 1L, 8L, LocalDateTime.of(2020, 1, 1, 0, 0));
        service.acknowledge(8L, 1L);
        assertThat(jdbc.queryForObject(
                "SELECT acknowledged_at FROM t_announcement_read WHERE announcement_id = 1 AND user_id = 8",
                LocalDateTime.class)).isEqualTo(LocalDateTime.of(2020, 1, 1, 0, 0));
    }

    @Test
    void readStatsCountsReadAndAcknowledged() {
        seedPublishedPopup(1L, 0, NOW.minusDays(1), null);
        service.markRead(7L, 1L);
        service.markRead(8L, 1L);
        service.acknowledge(8L, 1L);
        service.acknowledge(9L, 1L);

        var stats = service.readStats(1L);

        assertThat(stats.announcementId()).isEqualTo(1L);
        assertThat(stats.readCount()).isEqualTo(3L);
        assertThat(stats.acknowledgedCount()).isEqualTo(2L);
    }

    @Test
    void purgeUserDataRemovesOnlyTargetUser() {
        seedPublishedPopup(1L, 0, NOW.minusDays(1), null);
        service.markRead(7L, 1L);
        service.markRead(8L, 1L);

        service.purgeUserData(7L);

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM t_announcement_read WHERE user_id = 7", Long.class)).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM t_announcement_read WHERE user_id = 8", Long.class)).isEqualTo(1L);
        // 幂等：重复清理不再删别人的行
        service.purgeUserData(7L);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM t_announcement_read WHERE user_id = 8", Long.class)).isEqualTo(1L);
    }

    @Test
    void guestListHidesDraftAndScheduledRows() {
        seedAnnouncement(1L, "DRAFT", 0, false, null, null, null);
        seedAnnouncement(2L, "SCHEDULED", 0, false, null, null, NOW.plusHours(1));
        seedAnnouncement(3L, "PUBLISHED", 0, false, NOW.minusDays(1), null, null);

        PageResult<AnnouncementListItem> page = service.pagePublished(1, 10, null);

        // 缓存 miss 回源：只有 PUBLISHED 出现在公开列表，且游客骨架不携带用户态
        assertThat(page.total()).isEqualTo(1);
        assertThat(page.list()).singleElement().satisfies(item -> {
            assertThat(item.id()).isEqualTo(3L);
            assertThat(item.isRead()).isNull();
            assertThat(item.acknowledged()).isNull();
        });
    }
}
