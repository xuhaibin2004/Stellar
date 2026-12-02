package com.stellarloft.governance.service.impl;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.incrementer.DefaultIdentifierGenerator;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.common.sensitive.MatchMode;
import com.stellarloft.common.sensitive.SensitiveWordMatcher;
import com.stellarloft.common.sensitive.SensitiveWordRule;
import com.stellarloft.governance.client.UserFacade;
import com.stellarloft.governance.dto.SensitiveWordBatchImportRequest;
import com.stellarloft.governance.dto.SensitiveWordBatchStatusRequest;
import com.stellarloft.governance.dto.SensitiveWordCreateRequest;
import com.stellarloft.governance.dto.SensitiveWordDeactivateRequest;
import com.stellarloft.governance.dto.SensitiveWordQuery;
import com.stellarloft.governance.dto.SensitiveWordUpdateRequest;
import com.stellarloft.governance.map.ModerationLogMapper;
import com.stellarloft.governance.map.SensitiveWordMapper;
import com.stellarloft.governance.map.SensitiveWordMetaMapper;
import com.stellarloft.governance.service.ModerationLogService;
import com.stellarloft.governance.service.SensitiveWordService;
import com.stellarloft.governance.support.TestObjectProviders;
import com.stellarloft.governance.vo.AdminSensitiveWordItem;
import com.stellarloft.governance.vo.SensitiveWordBatchImportResponse;
import com.stellarloft.governance.vo.SensitiveWordBatchStatusResponse;
import com.stellarloft.governance.vo.SensitiveWordDryRunResponse;
import com.stellarloft.governance.vo.SensitiveWordLexiconStatusResponse;
import com.stellarloft.moderation.api.ModerationAction;
import com.stellarloft.moderation.api.SensitiveWordEntry;
import com.stellarloft.moderation.api.SensitiveWordSnapshot;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.ExecutorType;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.MyBatisExceptionTranslator;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 词库治理的 <b>真实 SQL</b> 回归（H2 {@code MODE=MySQL} + 真实 MyBatis-Plus + 真实事务）。
 *
 * <p>Mockito 覆盖不了这里要验证的语义，所以一律走真库：单行版本表的排他行锁如何把并发写串行化、
 * 条件启停的影响行数如何支撑幂等、批量导入是否只递增一次版本、物理删除是否真的释放唯一键、
 * 归一化变体是否撞唯一键、元数据缺行时能否自愈。
 *
 * <p><b>建表口径</b>：{@code V53__dynamic_sensitive_words.sql} 的逐字副本（见
 * {@link #V53_DDL}），仅两处 H2 适配：{@code normalized_word} 用 {@code VARCHAR_IGNORECASE(64)}
 * 模拟 MySQL 的 {@code utf8mb4_0900_ai_ci}，并去掉索引级 {@code COMMENT}（H2 2.3.x 报 42001）。
 * 迁移脚本改动时必须同步本文件的 DDL —— 与 {@code AnnouncementSqlTest} 的取舍一致
 * （governance 的测试类路径看不到 content-service 的 resources）。
 */
class SensitiveWordSqlTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 1, 10, 0);
    private static final long ADMIN = 9L;

    /** 静态基线（模拟 {@code stellar.moderation.sensitive-words}）：试词必须把它算进去 */
    private static final String BASELINE = "基线词";

    /**
     * V53 的 t_sensitive_word / t_sensitive_word_meta 建表语句（逐字副本 + H2 适配）。
     *
     * <p>刻意保留 {@code ON UPDATE CURRENT_TIMESTAMP}：它在 H2 2.3.232 {@code MODE=MySQL}
     * 下可解析并生效，去掉就等于测的不是生产 DDL。
     */
    private static final String[] V53_DDL = {
            "CREATE TABLE t_sensitive_word\n"
                    + "(\n"
                    + "    id              BIGINT       NOT NULL COMMENT '雪花 ID',\n"
                    + "    word            VARCHAR(64)  NOT NULL COMMENT '管理员录入词条（去首尾空白）',\n"
                    + "    normalized_word VARCHAR_IGNORECASE(64) NOT NULL COMMENT '归一化词条（NFKC + 去零宽 + 小写；唯一键防变体重复）',\n"
                    + "    category        VARCHAR(24)  NOT NULL DEFAULT 'OTHER' COMMENT '分类',\n"
                    + "    match_mode      VARCHAR(16)  NOT NULL DEFAULT 'CONTAINS' COMMENT '匹配模式',\n"
                    + "    is_active       TINYINT      NOT NULL DEFAULT 1 COMMENT '状态：1 启用 / 0 停用',\n"
                    + "    source          VARCHAR(16)  NOT NULL DEFAULT 'MANUAL' COMMENT '来源：MANUAL / IMPORT',\n"
                    + "    remark          VARCHAR(200) NULL COMMENT '管理员备注',\n"
                    + "    created_by      BIGINT       NOT NULL COMMENT '创建管理员 ID',\n"
                    + "    updated_by      BIGINT       NOT NULL COMMENT '最近修改管理员 ID',\n"
                    + "    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',\n"
                    + "    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',\n"
                    + "    PRIMARY KEY (id),\n"
                    + "    UNIQUE KEY uk_sensitive_word_norm (normalized_word),\n"
                    + "    KEY idx_sensitive_word_active_id (is_active, id),\n"
                    + "    KEY idx_sensitive_word_cat_active (category, is_active, id)\n"
                    + ") ENGINE = InnoDB\n"
                    + "  DEFAULT CHARSET = utf8mb4 COMMENT ='动态敏感词词库'",
            "CREATE TABLE t_sensitive_word_meta\n"
                    + "(\n"
                    + "    id         TINYINT  NOT NULL COMMENT '固定主键 1',\n"
                    + "    version    BIGINT   NOT NULL DEFAULT 1 COMMENT '单调递增词库版本号',\n"
                    + "    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最近变更时间',\n"
                    + "    PRIMARY KEY (id)\n"
                    + ") ENGINE = InnoDB\n"
                    + "  DEFAULT CHARSET = utf8mb4 COMMENT ='动态敏感词词库全局版本元数据'",
            "INSERT INTO t_sensitive_word_meta (id, version) VALUES (1, 1)"
    };

    private JdbcTemplate jdbc;
    private SensitiveWordMapper wordMapper;
    private SensitiveWordService service;
    private TransactionTemplate transactionTemplate;
    private SensitiveWordMatcher matcher;
    private ExecutorService pool;

    @BeforeEach
    void setUp() {
        DataSource dataSource = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:sensitive_word_" + UUID.randomUUID()
                        // LOCK_TIMEOUT 放大：并发用例里第二个事务要能在行锁上等到第一个提交
                        + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000",
                "sa", "");
        jdbc = new JdbcTemplate(dataSource);
        createSchema();

        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setEnvironment(new Environment("h2", new SpringManagedTransactionFactory(), dataSource));
        configuration.setMapUnderscoreToCamelCase(true);
        // 手工装配（非 Spring 容器）必须显式补上雪花 ID 生成器（MP insert 的 @TableId 要用）
        GlobalConfig globalConfig = GlobalConfigUtils.defaults();
        globalConfig.setIdentifierGenerator(new DefaultIdentifierGenerator());
        GlobalConfigUtils.setGlobalConfig(configuration, globalConfig);
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.H2));
        configuration.addInterceptor(interceptor);
        configuration.addMapper(SensitiveWordMapper.class);
        configuration.addMapper(SensitiveWordMetaMapper.class);
        configuration.addMapper(ModerationLogMapper.class);
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);
        SqlSessionTemplate session = new SqlSessionTemplate(factory, ExecutorType.SIMPLE,
                new MyBatisExceptionTranslator(dataSource, true));
        wordMapper = session.getMapper(SensitiveWordMapper.class);

        Clock clock = Clock.fixed(NOW.atZone(SHANGHAI).toInstant(), SHANGHAI);
        UserFacade userFacade = mock(UserFacade.class);
        when(userFacade.findBriefs(any())).thenReturn(java.util.Map.of());
        // 真实审计实现：每一条 SENSITIVE_WORD_* 都真实落库，才能断言 detail 不含词条
        ModerationLogService moderationLogService = new ModerationLogServiceImpl(
                session.getMapper(ModerationLogMapper.class), userFacade, clock);
        matcher = new SensitiveWordMatcher("");
        service = new SensitiveWordServiceImpl(
                wordMapper,
                session.getMapper(SensitiveWordMetaMapper.class),
                moderationLogService,
                matcher,
                TestObjectProviders.empty(),
                TestObjectProviders.empty(),
                // 静态基线：故意放一个词，验证「试词 = 基线 ∪ 动态库」而不是只看库
                BASELINE,
                clock);
        transactionTemplate = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        pool = Executors.newFixedThreadPool(2);
    }

    @AfterEach
    void tearDown() {
        if (pool != null) {
            pool.shutdownNow();
        }
    }

    // ===== 版本号与并发 =====

    @Test
    @DisplayName("新建：插入一行并只递增一次版本号，审计同事务落库")
    void createInsertsRowAndBumpsVersionOnce() {
        AdminSensitiveWordItem created = inTx(() -> service.create(ADMIN, create("Free", "ADVERTISEMENT", null, true, "工单#42")));

        assertThat(created.id()).isNotNull();
        assertThat(created.word()).isEqualTo("Free");
        assertThat(created.normalizedWord()).isEqualTo("free");
        assertThat(created.category()).isEqualTo("ADVERTISEMENT");
        assertThat(created.matchMode()).isEqualTo("CONTAINS");
        assertThat(created.active()).isTrue();
        assertThat(created.source()).isEqualTo("MANUAL");
        assertThat(created.createdBy()).isEqualTo(ADMIN);
        assertThat(currentVersion()).isEqualTo(2L);
        assertThat(countAudit(ModerationAction.SENSITIVE_WORD_CREATE)).isEqualTo(1);
    }

    @Test
    @DisplayName("并发两个写事务在 meta(id=1) 行锁上串行化：版本 +2 且两条审计都落库")
    void concurrentWritesSerializeOnTheMetaRowLock() throws Exception {
        List<Future<?>> futures = new ArrayList<>();
        for (String word : List.of("alpha", "beta")) {
            futures.add(pool.submit(() -> transactionTemplate.execute(tx -> {
                service.create(ADMIN, create(word));
                return null;
            })));
        }
        for (Future<?> future : futures) {
            future.get(15, TimeUnit.SECONDS);
        }

        assertThat(currentVersion()).isEqualTo(3L);
        assertThat(countRows("t_sensitive_word")).isEqualTo(2);
        assertThat(countAudit(ModerationAction.SENSITIVE_WORD_CREATE)).isEqualTo(2);
    }

    @Test
    @DisplayName("meta 缺行时首次写自愈插入 version=1（非迁移路径部署也不至于永久 0 版本）")
    void missingMetaRowIsHealedOnFirstWrite() {
        jdbc.update("DELETE FROM t_sensitive_word_meta");
        // 无法证明「无变化」时一律返回全量，消费端据此完成首份装载
        assertThat(service.snapshot(-1).changed()).isTrue();
        assertThat(service.snapshot(-1).version()).isZero();

        inTx(() -> service.create(ADMIN, create("alpha")));

        assertThat(currentVersion()).isEqualTo(1L);
    }

    @Test
    @DisplayName("失败不推进版本：归一化撞唯一键抛 409 且版本号原地不动")
    void failedCreateDoesNotAdvanceVersion() {
        inTx(() -> service.create(ADMIN, create("Free")));

        for (String variant : List.of("FREE", "Ｆｒｅｅ", " free ")) {
            assertThatThrownBy(() -> inTx(() -> service.create(ADMIN, create(variant))))
                    .as("变体 %s 应撞唯一键", variant)
                    .isInstanceOf(BizException.class)
                    .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                            .isEqualTo(ErrorCode.DUPLICATE_RESOURCE));
        }
        assertThat(countRows("t_sensitive_word")).isEqualTo(1);
        assertThat(currentVersion()).isEqualTo(2L);
    }

    // ===== 生命周期：停用 vs 删除 =====

    @Test
    @DisplayName("启停幂等：只有状态真正翻转才递增版本与写审计")
    void activateAndDeactivateAreIdempotent() {
        AdminSensitiveWordItem created = inTx(
                () -> service.create(ADMIN, create("alpha", null, null, false, null)));
        assertThat(created.active()).isFalse();

        inTx(() -> service.activate(ADMIN, created.id()));
        assertThat(currentVersion()).isEqualTo(3L);
        // 第二次启用：已是启用态，不递增、不审计
        inTx(() -> service.activate(ADMIN, created.id()));
        assertThat(currentVersion()).isEqualTo(3L);
        assertThat(countAudit(ModerationAction.SENSITIVE_WORD_ACTIVATE)).isEqualTo(1);

        inTx(() -> service.deactivate(ADMIN, created.id(), new SensitiveWordDeactivateRequest("误杀反馈")));
        assertThat(currentVersion()).isEqualTo(4L);
        inTx(() -> service.deactivate(ADMIN, created.id(), null));
        assertThat(currentVersion()).isEqualTo(4L);
        assertThat(countAudit(ModerationAction.SENSITIVE_WORD_DEACTIVATE)).isEqualTo(1);
    }

    @Test
    @DisplayName("物理删除释放唯一键（同名词可重新录入），而停用仍占着唯一键")
    void deleteIsPhysicalButDeactivateKeepsTheUniqueKey() {
        AdminSensitiveWordItem created = inTx(() -> service.create(ADMIN, create("alpha")));
        inTx(() -> service.delete(ADMIN, created.id()));

        assertThat(countRows("t_sensitive_word")).isZero();
        assertThat(currentVersion()).isEqualTo(3L);
        // 删除后可重新录入同名词（这正是「删除」与「停用」的分工）
        AdminSensitiveWordItem again = inTx(() -> service.create(ADMIN, create("alpha")));
        assertThat(again.id()).isNotEqualTo(created.id());
        assertThat(countAudit(ModerationAction.SENSITIVE_WORD_DELETE)).isEqualTo(1);

        inTx(() -> service.deactivate(ADMIN, again.id(), null));
        assertThatThrownBy(() -> inTx(() -> service.create(ADMIN, create("ALPHA"))))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.DUPLICATE_RESOURCE));
    }

    @Test
    @DisplayName("编辑：重算归一化词、保留启用状态、可空字段「未提供 = 保持原值」")
    void updateRecomputesNormalizedWordAndKeepsUnsetFields() {
        AdminSensitiveWordItem created = inTx(
                () -> service.create(ADMIN, create("Free", "ADVERTISEMENT", "CONTAINS", true, "old")));

        AdminSensitiveWordItem updated = inTx(() -> service.update(ADMIN, created.id(),
                new SensitiveWordUpdateRequest("ＦＲＥＥ", "SPAM", "WHOLE_WORD", "new")));
        assertThat(updated.word()).isEqualTo("ＦＲＥＥ");
        assertThat(updated.normalizedWord()).isEqualTo("free");
        assertThat(updated.category()).isEqualTo("SPAM");
        assertThat(updated.matchMode()).isEqualTo("WHOLE_WORD");
        assertThat(updated.active()).isTrue();
        assertThat(updated.remark()).isEqualTo("new");
        // 显式写更新时间（不依赖 MySQL 的 ON UPDATE），后台列表正是按这一列倒序
        assertThat(updated.updatedAt()).isEqualTo(NOW);

        AdminSensitiveWordItem kept = inTx(() -> service.update(ADMIN, created.id(),
                new SensitiveWordUpdateRequest("Free", null, null, null)));
        assertThat(kept.category()).isEqualTo("SPAM");
        assertThat(kept.matchMode()).isEqualTo("WHOLE_WORD");
        assertThat(kept.remark()).isEqualTo("new");

        AdminSensitiveWordItem cleared = inTx(() -> service.update(ADMIN, created.id(),
                new SensitiveWordUpdateRequest("Free", null, null, "")));
        assertThat(cleared.remark()).isNull();
        assertThat(currentVersion()).isEqualTo(5L);
    }

    // ===== 批量 =====

    @Test
    @DisplayName("批量导入：整批只递增一次版本、只写一条审计；批内变体去重，库中已有计入 skipped")
    void batchImportBumpsVersionOnceAndSkipsExistingWords() {
        inTx(() -> service.create(ADMIN, create("alpha")));

        SensitiveWordBatchImportResponse response = inTx(() -> service.batchImport(ADMIN,
                new SensitiveWordBatchImportRequest(
                        List.of("alpha", "beta", "Beta", "gamma"), "SPAM", null, true, null)));

        assertThat(response.submitted()).isEqualTo(4);
        assertThat(response.imported()).isEqualTo(2);
        assertThat(response.skipped()).isEqualTo(1);
        assertThat(response.version()).isEqualTo(3L);
        assertThat(currentVersion()).isEqualTo(3L);
        assertThat(countAudit(ModerationAction.SENSITIVE_WORD_BATCH_IMPORT)).isEqualTo(1);
        assertThat(countRows("t_sensitive_word")).isEqualTo(3);
        // 导入行的来源标记与统一分类
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM t_sensitive_word WHERE source = 'IMPORT' AND category = 'SPAM'",
                Integer.class)).isEqualTo(2);
    }

    @Test
    @DisplayName("skipDuplicates=false：只要有一条已存在就整批拒绝，一行都不写")
    void batchImportRejectsWholeBatchWhenDuplicatesAreNotAllowed() {
        inTx(() -> service.create(ADMIN, create("alpha")));

        assertThatThrownBy(() -> inTx(() -> service.batchImport(ADMIN,
                new SensitiveWordBatchImportRequest(List.of("beta", "alpha"), null, null, false, null))))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.DUPLICATE_RESOURCE));

        assertThat(countRows("t_sensitive_word")).isEqualTo(1);
        assertThat(currentVersion()).isEqualTo(2L);
    }

    @Test
    @DisplayName("批量导入含非法词条：整批 400，绝不部分成功")
    void batchImportRejectsInvalidEntries() {
        assertThatThrownBy(() -> inTx(() -> service.batchImport(ADMIN,
                new SensitiveWordBatchImportRequest(List.of("ok", "   "), null, null, true, null))))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThat(countRows("t_sensitive_word")).isZero();
    }

    @Test
    @DisplayName("批量启停：只有真正翻转的行计入 updated，updated=0 时不递增版本")
    void batchStatusOnlyCountsRealFlips() {
        AdminSensitiveWordItem a = inTx(() -> service.create(ADMIN, create("alpha")));
        AdminSensitiveWordItem b = inTx(() -> service.create(ADMIN, create("beta")));
        long versionBefore = currentVersion();

        SensitiveWordBatchStatusResponse first = inTx(() -> service.batchStatus(ADMIN,
                new SensitiveWordBatchStatusRequest(List.of(a.id(), b.id(), 999_999L), false, "批量下线")));
        assertThat(first.requested()).isEqualTo(3);
        assertThat(first.updated()).isEqualTo(2);
        assertThat(first.version()).isEqualTo(versionBefore + 1);

        SensitiveWordBatchStatusResponse again = inTx(() -> service.batchStatus(ADMIN,
                new SensitiveWordBatchStatusRequest(List.of(a.id(), b.id()), false, null)));
        assertThat(again.updated()).isZero();
        assertThat(again.version()).isEqualTo(versionBefore + 1);
        assertThat(currentVersion()).isEqualTo(versionBefore + 1);
    }

    // ===== 快照 =====

    @Test
    @DisplayName("快照：只下发启用词条与最小字段；版本未前进时 changed=false 且不扫词条表")
    void snapshotSendsOnlyActiveRulesAndShortCircuitsOnSameVersion() {
        inTx(() -> service.create(ADMIN, create("alpha")));
        inTx(() -> service.create(ADMIN, create("beta", "ABUSE", "WHOLE_WORD", true, null)));
        inTx(() -> service.create(ADMIN, create("gamma", null, null, false, null)));

        SensitiveWordSnapshot full = service.snapshot(-1);
        assertThat(full.version()).isEqualTo(4L);
        assertThat(full.changed()).isTrue();
        assertThat(full.words()).extracting(SensitiveWordEntry::normalizedWord)
                .containsExactly("alpha", "beta");
        assertThat(full.words()).extracting(SensitiveWordEntry::matchMode)
                .containsExactly("CONTAINS", "WHOLE_WORD");
        assertThat(full.updatedAt()).isNotNull();

        SensitiveWordSnapshot unchanged = service.snapshot(4L);
        assertThat(unchanged.changed()).isFalse();
        assertThat(unchanged.words()).isEmpty();
        assertThat(unchanged.version()).isEqualTo(4L);

        // 落后一个版本：返回全量，消费端据此整体替换（停用/删除才会真正撤销）
        SensitiveWordSnapshot stale = service.snapshot(3L);
        assertThat(stale.changed()).isTrue();
        assertThat(stale.words()).hasSize(2);

        // 本地 Supplier 与内部 RPC 走同一条读路径
        assertThat(service.fetchIfUpdated(4L)).isPresent();
        assertThat(service.fetchIfUpdated(4L).orElseThrow().changed()).isFalse();
    }

    @Test
    @DisplayName("停用后快照不再下发该词：动态集是「全量最新启用集」而非增量累加")
    void deactivatedWordDisappearsFromSnapshot() {
        AdminSensitiveWordItem created = inTx(() -> service.create(ADMIN, create("alpha")));
        assertThat(service.snapshot(-1).words()).hasSize(1);

        inTx(() -> service.deactivate(ADMIN, created.id(), null));

        assertThat(service.snapshot(-1).words()).isEmpty();
        assertThat(service.snapshot(-1).version()).isEqualTo(3L);
    }

    // ===== 列表、试词、巡检 =====

    @Test
    @DisplayName("后台列表：关键词剥通配符、分类/模式/状态筛选、ALL 不过滤")
    void adminPageFiltersAndStripsWildcards() {
        inTx(() -> service.create(ADMIN, create("Free", "ADVERTISEMENT", null, true, null)));
        inTx(() -> service.create(ADMIN, create("赌博", "ILLEGAL", null, true, null)));
        inTx(() -> service.create(ADMIN, create("Casino", "ADVERTISEMENT", null, false, null)));

        assertThat(page("free", null, null, null).total()).isEqualTo(1);
        assertThat(page(null, "ADVERTISEMENT", null, null).total()).isEqualTo(2);
        assertThat(page(null, null, false, null).total()).isEqualTo(1);
        assertThat(page(null, null, null, "CONTAINS").total()).isEqualTo(3);
        assertThat(page(null, "ALL", null, "ALL").total()).isEqualTo(3);
        // 通配符被剥离：a%b 退化成 ab，不会放大结果集
        assertThat(SensitiveWordQuery.of("a%b", null, null, null).keyword()).isEqualTo("ab");
        assertThat(page("a%b", null, null, null).total()).isZero();
        // 只有通配符的关键词退化为「不过滤」，不会变成 LIKE '%%'
        assertThat(SensitiveWordQuery.of("%", null, null, null).hasKeyword()).isFalse();
        assertThat(page("%", null, null, null).total()).isEqualTo(3);
    }

    @Test
    @DisplayName("非法筛选值在进库前就被拦成 400")
    void illegalFiltersAreRejectedBeforeHittingTheDatabase() {
        assertThatThrownBy(() -> SensitiveWordQuery.of(null, "GALLERY", null, null))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThatThrownBy(() -> SensitiveWordQuery.of(null, null, null, "REGEX"))
                .isInstanceOf(BizException.class);
    }

    @Test
    @DisplayName("试词：命中给出分类归因，未命中为空；分类来自动态词库而非静态基线")
    void dryRunReportsHitAndMatchedCategories() {
        inTx(() -> service.create(ADMIN, create("赌博", "ILLEGAL", null, true, null)));
        inTx(() -> service.create(ADMIN, create("spam", "ADVERTISEMENT", null, true, null)));
        installIntoMatcher();

        SensitiveWordDryRunResponse hit = service.dryRun("我要赌博一下");
        assertThat(hit.hit()).isTrue();
        assertThat(hit.matchedCategories()).containsExactly("ILLEGAL");
        // 静态基线 1 条 + 动态 2 条
        assertThat(hit.matcherWordCount()).isEqualTo(3);
        assertThat(hit.dynamicVersion()).isEqualTo(3L);

        SensitiveWordDryRunResponse miss = service.dryRun("这是一段完全正常的文本");
        assertThat(miss.hit()).isFalse();
        assertThat(miss.matchedCategories()).isEmpty();
    }

    @Test
    @DisplayName("试词按配置真值作答：本机内核未追平时也不会把刚录入的违规词误判为放行")
    void dryRunAnswersFromTheDatabaseEvenWhenTheLocalMatcherLags() {
        // 刻意不调用 installIntoMatcher()：本机内核仍是 0 词 0 版本（等价于「刚部署还没对账」）
        assertThat(matcher.dynamicVersion()).isZero();
        assertThat(matcher.effectiveWordCount()).isZero();

        inTx(() -> service.create(ADMIN, create("赌博", "ILLEGAL", null, true, null)));

        SensitiveWordDryRunResponse response = service.dryRun("我要赌博一下");
        assertThat(response.hit()).as("试词必须按数据库真值作答，而不是本机陈旧内核").isTrue();
        assertThat(response.matchedCategories()).containsExactly("ILLEGAL");
        assertThat(response.dynamicVersion()).isEqualTo(2L);
        // 诊断不改动生产匹配路径：本机内核仍然保持原样
        assertThat(matcher.dynamicVersion()).isZero();
    }

    @Test
    @DisplayName("试词把静态基线算进去：命中基线时 hit=true 但分类为空（静态词条没有分类）")
    void dryRunIncludesTheStaticBaseline() {
        SensitiveWordDryRunResponse baselineHit = service.dryRun("这里有基线词");
        assertThat(baselineHit.hit()).isTrue();
        assertThat(baselineHit.matchedCategories()).isEmpty();
        assertThat(baselineHit.matcherWordCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("停用的词条不参与试词（试的是当前生效配置）")
    void dryRunIgnoresDeactivatedWords() {
        AdminSensitiveWordItem created = inTx(() -> service.create(ADMIN, create("赌博", "ILLEGAL", null, true, null)));
        assertThat(service.dryRun("赌博").hit()).isTrue();

        inTx(() -> service.deactivate(ADMIN, created.id(), null));

        assertThat(service.dryRun("赌博").hit()).isFalse();
    }

    @Test
    @DisplayName("巡检：数据库版本与本机内核版本并排，计数按启停分开")
    void statusReportsDbAndLocalVersionSideBySide() {
        inTx(() -> service.create(ADMIN, create("alpha")));
        inTx(() -> service.create(ADMIN, create("beta", null, null, false, null)));

        SensitiveWordLexiconStatusResponse status = service.status();
        assertThat(status.dbVersion()).isEqualTo(3L);
        // 本机内核还没被喂过：这正是「刚部署完还没对账」的可观测形态
        assertThat(status.localMatcherVersion()).isZero();
        assertThat(status.activeCount()).isEqualTo(1);
        assertThat(status.inactiveCount()).isEqualTo(1);
        assertThat(status.staticBaselineCount()).isZero();
        assertThat(status.effectiveCount()).isZero();
        assertThat(status.redisSyncEnabled()).isFalse();
        assertThat(status.lastUpdatedAt()).isNotNull();

        installIntoMatcher();
        assertThat(service.status().localMatcherVersion()).isEqualTo(3L);
        assertThat(service.status().effectiveCount()).isEqualTo(1);
    }

    // ===== 保密 =====

    @Test
    @DisplayName("审计 detail 只写长度与结构化元信息，绝不含词条原文（日志可导出，这是硬红线）")
    void auditDetailNeverContainsTheWord() {
        String secret = "极端违规样本ABC";
        AdminSensitiveWordItem created = inTx(
                () -> service.create(ADMIN, create(secret, "ABUSE", null, true, "工单#42")));

        String detail = jdbc.queryForObject(
                "SELECT detail FROM t_moderation_log WHERE action = ? AND target_id = ?",
                String.class, ModerationAction.SENSITIVE_WORD_CREATE, created.id());

        assertThat(detail).doesNotContain(secret).doesNotContain("极端违规");
        assertThat(detail).contains("wordLen=" + secret.length());
        assertThat(detail).contains("category=ABUSE", "matchMode=CONTAINS", "active=1", "工单#42");
    }

    @Test
    @DisplayName("审计落库的 target_type 是 SENSITIVE_WORD（不是按首个下划线切出的 SENSITIVE）")
    void auditTargetTypeIsSensitiveWord() {
        AdminSensitiveWordItem created = inTx(() -> service.create(ADMIN, create("alpha")));

        assertThat(jdbc.queryForObject(
                "SELECT target_type FROM t_moderation_log WHERE target_id = ?",
                String.class, created.id())).isEqualTo("SENSITIVE_WORD");
    }

    // ===== 夹具 =====

    private SensitiveWordCreateRequest create(String word) {
        return create(word, null, null, true, null);
    }

    private SensitiveWordCreateRequest create(String word, String category, String matchMode,
                                              Boolean active, String remark) {
        return new SensitiveWordCreateRequest(word, category, matchMode, active, remark);
    }

    private PageResult<AdminSensitiveWordItem> page(String keyword, String category, Boolean active, String matchMode) {
        return service.adminPage(SensitiveWordQuery.of(keyword, category, active, matchMode), 1, 10);
    }

    /** 把库里的启用词条装进本机内核（模拟协调器完成一次同步） */
    private void installIntoMatcher() {
        SensitiveWordSnapshot snapshot = service.snapshot(-1);
        List<SensitiveWordRule> rules = snapshot.words().stream()
                .map(entry -> new SensitiveWordRule(entry.normalizedWord(), MatchMode.fromCode(entry.matchMode())))
                .toList();
        matcher.updateDynamicRules(rules, snapshot.version(), true);
    }

    private <T> T inTx(java.util.function.Supplier<T> action) {
        return transactionTemplate.execute(status -> action.get());
    }

    private void inTx(Runnable action) {
        transactionTemplate.executeWithoutResult(status -> action.run());
    }

    private Long currentVersion() {
        return jdbc.queryForObject("SELECT version FROM t_sensitive_word_meta WHERE id = 1", Long.class);
    }

    private int countRows(String table) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
        return count == null ? 0 : count;
    }

    private int countAudit(String action) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM t_moderation_log WHERE action = ?", Integer.class, action);
        return count == null ? 0 : count;
    }

    private void createSchema() {
        // 审计表（列集与 ModerationLogServiceImplSqlTest 的 V5 + V34 口径一致）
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
        for (String ddl : V53_DDL) {
            jdbc.execute(ddl);
        }
    }
}
