package com.stellarloft.governance.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.common.lexicon.RedisSensitiveWordSyncPublisher;
import com.stellarloft.common.lexicon.SensitiveWordSyncCoordinator;
import com.stellarloft.common.lexicon.SensitiveWordSyncPublisher;
import com.stellarloft.common.outbox.AfterCommitExecutor;
import com.stellarloft.common.sensitive.MatchMode;
import com.stellarloft.common.sensitive.SensitiveWordMatcher;
import com.stellarloft.common.sensitive.SensitiveWordNormalizer;
import com.stellarloft.common.sensitive.SensitiveWordRule;
import com.stellarloft.governance.converter.SensitiveWordConverter;
import com.stellarloft.governance.dto.SensitiveWordBatchImportRequest;
import com.stellarloft.governance.dto.SensitiveWordBatchStatusRequest;
import com.stellarloft.governance.dto.SensitiveWordCreateRequest;
import com.stellarloft.governance.dto.SensitiveWordDeactivateRequest;
import com.stellarloft.governance.dto.SensitiveWordQuery;
import com.stellarloft.governance.dto.SensitiveWordUpdateRequest;
import com.stellarloft.governance.entity.SensitiveWord;
import com.stellarloft.governance.map.SensitiveWordMapper;
import com.stellarloft.governance.map.SensitiveWordMetaMapper;
import com.stellarloft.governance.service.ModerationLogService;
import com.stellarloft.governance.service.SensitiveWordService;
import com.stellarloft.governance.vo.AdminSensitiveWordItem;
import com.stellarloft.governance.vo.SensitiveWordBatchImportResponse;
import com.stellarloft.governance.vo.SensitiveWordBatchStatusResponse;
import com.stellarloft.governance.vo.SensitiveWordDryRunResponse;
import com.stellarloft.governance.vo.SensitiveWordLexiconStatusResponse;
import com.stellarloft.moderation.api.ModerationAction;
import com.stellarloft.moderation.api.ModerationTargetType;
import com.stellarloft.moderation.api.SensitiveWordConstants;
import com.stellarloft.moderation.api.SensitiveWordEntry;
import com.stellarloft.moderation.api.SensitiveWordSnapshot;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 词库治理实现。
 *
 * <p><b>锁序</b>：每个写方法进事务后的第一条 SQL 都是
 * {@link SensitiveWordMetaMapper#selectVersionForUpdate()}。它拿 {@code t_sensitive_word_meta(id=1)}
 * 的排他行锁并持有到提交，于是「词表变更的提交顺序」与「版本号递增顺序」被数据库层面绑死。
 * 这同时解决三件事：版本号倒挂、并发导入同一归一化词的校验竞态、以及快照读到的
 * 「版本号与词条不同源」。
 *
 * <p><b>为什么快照要在事务内构造</b>：{@code incrementVersion()} 之后、事务提交之前读
 * {@code selectActiveRules()}，读到的正是「本版本号对应的词表」。若改成提交后再读，
 * 另一个管理员的下一次写入可能已经插进来，快照就会带着 {@code v10} 的版本号装 {@code v11} 的词。
 *
 * <p><b>失败隔离</b>：本机重载与 Redis 广播都在 {@link AfterCommitExecutor} 里执行，
 * 任一失败只记 WARN，管理员照样拿到 201/200。数据库已提交，广播失败还有 30s 周期对账兜底。
 *
 * <p><b>保密纪律</b>：本类任何日志与审计 {@code detail} 都不出现词条原文——
 * 只写 {@code id / version / wordLen / category / matchMode / active / source}。
 * 试词入口（{@link #dryRun}）连样本都不落日志。
 */
@Slf4j
@Service
public class SensitiveWordServiceImpl implements SensitiveWordService {

    /** 审计 detail 里备注类字段的截断长度（detail 列宽 500，留足其它字段的余量） */
    private static final int MAX_DETAIL_EXTRA = 120;

    private final SensitiveWordMapper sensitiveWordMapper;
    private final SensitiveWordMetaMapper sensitiveWordMetaMapper;
    private final ModerationLogService moderationLogService;
    private final SensitiveWordMatcher matcher;
    private final ObjectProvider<SensitiveWordSyncCoordinator> coordinatorProvider;
    private final ObjectProvider<SensitiveWordSyncPublisher> publisherProvider;
    private final String staticBaseline;
    private final Clock clock;

    @Autowired
    public SensitiveWordServiceImpl(SensitiveWordMapper sensitiveWordMapper,
                                    SensitiveWordMetaMapper sensitiveWordMetaMapper,
                                    ModerationLogService moderationLogService,
                                    SensitiveWordMatcher matcher,
                                    ObjectProvider<SensitiveWordSyncCoordinator> coordinatorProvider,
                                    ObjectProvider<SensitiveWordSyncPublisher> publisherProvider,
                                    @Value("${stellar.moderation.sensitive-words:}") String staticBaseline) {
        this(sensitiveWordMapper, sensitiveWordMetaMapper, moderationLogService, matcher,
                coordinatorProvider, publisherProvider, staticBaseline,
                Clock.system(ZoneId.of("Asia/Shanghai")));
    }

    SensitiveWordServiceImpl(SensitiveWordMapper sensitiveWordMapper,
                             SensitiveWordMetaMapper sensitiveWordMetaMapper,
                             ModerationLogService moderationLogService,
                             SensitiveWordMatcher matcher,
                             ObjectProvider<SensitiveWordSyncCoordinator> coordinatorProvider,
                             ObjectProvider<SensitiveWordSyncPublisher> publisherProvider,
                             String staticBaseline,
                             Clock clock) {
        this.sensitiveWordMapper = sensitiveWordMapper;
        this.sensitiveWordMetaMapper = sensitiveWordMetaMapper;
        this.moderationLogService = moderationLogService;
        this.matcher = matcher;
        this.coordinatorProvider = coordinatorProvider;
        this.publisherProvider = publisherProvider;
        this.staticBaseline = staticBaseline == null ? "" : staticBaseline;
        this.clock = clock;
    }

    // ===== 读：后台列表与详情 =====

    @Override
    @Transactional(readOnly = true)
    public PageResult<AdminSensitiveWordItem> adminPage(SensitiveWordQuery query, int page, int pageSize) {
        SensitiveWordQuery effective = query == null
                ? SensitiveWordQuery.of(null, null, null, null)
                : query;
        LambdaQueryWrapper<SensitiveWord> wrapper = new LambdaQueryWrapper<>();
        if (effective.hasKeyword()) {
            // 原文列在 MySQL（utf8mb4_*_ci）不区分大小写、H2 默认区分；
            // 归一化列存的恒是小写，因此用「小写关键词查归一化列」把两边口径拉齐。
            String lowered = SensitiveWordNormalizer.normalizeWord(effective.keyword());
            wrapper.and(nested -> nested
                    .like(SensitiveWord::getWord, effective.keyword())
                    .or()
                    .like(SensitiveWord::getNormalizedWord, lowered));
        }
        if (effective.category() != null) {
            wrapper.eq(SensitiveWord::getCategory, effective.category());
        }
        if (effective.matchMode() != null) {
            wrapper.eq(SensitiveWord::getMatchMode, effective.matchMode());
        }
        if (effective.active() != null) {
            wrapper.eq(SensitiveWord::getIsActive, effective.active() ? 1 : 0);
        }
        wrapper.orderByDesc(SensitiveWord::getUpdatedAt).orderByDesc(SensitiveWord::getId);
        Page<SensitiveWord> result = sensitiveWordMapper.selectPage(new Page<>(page, pageSize), wrapper);
        return new PageResult<>(
                result.getRecords().stream().map(SensitiveWordConverter::toAdminItem).toList(),
                (int) result.getTotal(), (int) result.getCurrent(), (int) result.getSize());
    }

    @Override
    @Transactional(readOnly = true)
    public AdminSensitiveWordItem detail(Long id) {
        return SensitiveWordConverter.toAdminItem(requireRow(id));
    }

    // ===== 写：单条 CRUD 与启停 =====

    @Override
    @Transactional
    public AdminSensitiveWordItem create(Long operatorId, SensitiveWordCreateRequest request) {
        long baseVersion = lockVersion();
        String word = requireWord(request.word());
        String normalized = SensitiveWordNormalizer.normalizeWord(word);
        String category = canonicalCategoryOrDefault(request.category(), SensitiveWordConstants.CATEGORY_OTHER);
        String matchMode = canonicalMatchModeOrDefault(request.matchMode(),
                SensitiveWordConstants.MATCH_MODE_CONTAINS);
        boolean active = request.active() == null || request.active();
        String remark = trimToNull(request.remark());

        SensitiveWord clash = sensitiveWordMapper.selectByNormalizedWord(normalized);
        if (clash != null) {
            throw duplicate();
        }

        SensitiveWord row = new SensitiveWord();
        row.setWord(word);
        row.setNormalizedWord(normalized);
        row.setCategory(category);
        row.setMatchMode(matchMode);
        row.setIsActive(active ? 1 : 0);
        row.setSource(SensitiveWord.SOURCE_MANUAL);
        row.setRemark(remark);
        row.setCreatedBy(operatorId);
        row.setUpdatedBy(operatorId);
        try {
            sensitiveWordMapper.insert(row);
        } catch (DuplicateKeyException e) {
            // 预检与插入之间可能有并发写入者；唯一键是最终防线
            throw duplicate();
        }

        long newVersion = bumpVersion(baseVersion);
        audit(operatorId, ModerationAction.SENSITIVE_WORD_CREATE, row.getId(), detailOf(row, null, null));
        publishAfterCommit(newVersion, ModerationAction.SENSITIVE_WORD_CREATE);
        log.info("敏感词创建: id={}, operatorId={}, version={}, active={}",
                row.getId(), operatorId, newVersion, active);
        return SensitiveWordConverter.toAdminItem(requireRow(row.getId()));
    }

    @Override
    @Transactional
    public AdminSensitiveWordItem update(Long operatorId, Long id, SensitiveWordUpdateRequest request) {
        long baseVersion = lockVersion();
        SensitiveWord row = requireRow(id);
        String word = requireWord(request.word());
        String normalized = SensitiveWordNormalizer.normalizeWord(word);
        // 可空字段语义统一为「未提供 = 保持原值」：省略分类不该把它重置成 OTHER，
        // 省略匹配模式更不该把 WHOLE_WORD 悄悄放宽成 CONTAINS（那是开了一条绕过路径）。
        String category = StringUtils.hasText(request.category())
                ? canonicalCategoryOrDefault(request.category(), row.getCategory())
                : row.getCategory();
        String matchMode = StringUtils.hasText(request.matchMode())
                ? canonicalMatchModeOrDefault(request.matchMode(), row.getMatchMode())
                : row.getMatchMode();
        String remark = request.remark() == null ? row.getRemark() : trimToNull(request.remark());

        if (!normalized.equals(row.getNormalizedWord())) {
            SensitiveWord clash = sensitiveWordMapper.selectByNormalizedWord(normalized);
            if (clash != null && !clash.getId().equals(id)) {
                throw duplicate();
            }
        }

        row.setWord(word);
        row.setNormalizedWord(normalized);
        row.setCategory(category);
        row.setMatchMode(matchMode);
        row.setRemark(remark);
        row.setUpdatedBy(operatorId);
        // 显式写更新时间而不是依赖 MySQL 的 ON UPDATE：H2 对 ON UPDATE 的支持随版本而变，
        // 显式赋值让两个库的 updated_at 语义一致（后台列表正是按这一列倒序）。
        row.setUpdatedAt(LocalDateTime.now(clock));
        try {
            // 必须显式列出每一列而不是 updateById：后者按 NOT_NULL 策略生成 SET，
            // 传 null 的 remark 会被整列跳过，于是「清空备注」永远清不掉。
            sensitiveWordMapper.updateWordById(row);
        } catch (DuplicateKeyException e) {
            throw duplicate();
        }

        long newVersion = bumpVersion(baseVersion);
        audit(operatorId, ModerationAction.SENSITIVE_WORD_UPDATE, id, detailOf(row, null, null));
        publishAfterCommit(newVersion, ModerationAction.SENSITIVE_WORD_UPDATE);
        log.info("敏感词编辑: id={}, operatorId={}, version={}", id, operatorId, newVersion);
        return SensitiveWordConverter.toAdminItem(requireRow(id));
    }

    @Override
    @Transactional
    public AdminSensitiveWordItem activate(Long operatorId, Long id) {
        return setActive(operatorId, id, true, null);
    }

    @Override
    @Transactional
    public AdminSensitiveWordItem deactivate(Long operatorId, Long id, SensitiveWordDeactivateRequest request) {
        return setActive(operatorId, id, false, request == null ? null : request.reason());
    }

    /**
     * 启停共用路径。
     *
     * <p>幂等判定只看条件更新的影响行数（{@code WHERE is_active <> target}）：
     * 0 行 = 行不存在（上面已 404）或已是目标状态，两种情况都不递增版本、不写审计、不广播。
     * 「先查后写」做不到这一点——并发下两次点击都会读到旧状态，于是审计里出现两条。
     */
    private AdminSensitiveWordItem setActive(Long operatorId, Long id, boolean active, String reason) {
        long baseVersion = lockVersion();
        SensitiveWord row = requireRow(id);
        int updated = sensitiveWordMapper.updateActiveById(id, active ? 1 : 0, operatorId);
        if (updated == 0) {
            return SensitiveWordConverter.toAdminItem(row);
        }
        long newVersion = bumpVersion(baseVersion);
        String action = active
                ? ModerationAction.SENSITIVE_WORD_ACTIVATE
                : ModerationAction.SENSITIVE_WORD_DEACTIVATE;
        audit(operatorId, action, id, detailOf(row, active, reason));
        publishAfterCommit(newVersion, action);
        log.info("敏感词{}: id={}, operatorId={}, version={}", active ? "启用" : "停用", id, operatorId, newVersion);
        return SensitiveWordConverter.toAdminItem(requireRow(id));
    }

    @Override
    @Transactional
    public void delete(Long operatorId, Long id) {
        long baseVersion = lockVersion();
        SensitiveWord row = requireRow(id);
        if (sensitiveWordMapper.deleteById(id) == 0) {
            throw notFound();
        }
        // 一律递增版本号（即使删的是停用词）：版本号只增不减是消费端拒绝回退的前提，
        // 且「删了一条停用词」同样改变了库里的词表状态，不值得为省一次广播开特例。
        long newVersion = bumpVersion(baseVersion);
        audit(operatorId, ModerationAction.SENSITIVE_WORD_DELETE, id,
                detailOf(row, null, null) + ", deleted=true");
        publishAfterCommit(newVersion, ModerationAction.SENSITIVE_WORD_DELETE);
        log.info("敏感词删除: id={}, operatorId={}, version={}", id, operatorId, newVersion);
    }

    // ===== 写：批量 =====

    @Override
    @Transactional
    public SensitiveWordBatchImportResponse batchImport(Long operatorId, SensitiveWordBatchImportRequest request) {
        long baseVersion = lockVersion();
        String category = canonicalCategoryOrDefault(request.category(), SensitiveWordConstants.CATEGORY_OTHER);
        String matchMode = canonicalMatchModeOrDefault(request.matchMode(),
                SensitiveWordConstants.MATCH_MODE_CONTAINS);
        boolean skipDuplicates = request.skipDuplicates() == null || request.skipDuplicates();
        String remark = trimToNull(request.remark());
        List<String> submitted = request.words();

        // 归一化 + 批内去重（保留录入顺序）。任何一条不合法都整批拒绝：
        // 「部分成功」会让管理员无法判断到底哪些词进去了。
        Map<String, String> unique = new LinkedHashMap<>();
        for (String raw : submitted) {
            String word = tryRequireWord(raw);
            if (word == null) {
                throw new BizException(ErrorCode.VALIDATION_FAILED,
                        "存在空白或超长的词条（原文与归一化后都不能超过 "
                                + SensitiveWordConstants.MAX_WORD_LENGTH + " 个字符），整批未导入");
            }
            unique.putIfAbsent(SensitiveWordNormalizer.normalizeWord(word), word);
        }

        Set<String> existing = new HashSet<>(
                sensitiveWordMapper.selectExistingNormalizedWords(new ArrayList<>(unique.keySet())));
        List<SensitiveWord> pending = new ArrayList<>(unique.size());
        int skipped = 0;
        for (Map.Entry<String, String> entry : unique.entrySet()) {
            if (existing.contains(entry.getKey())) {
                if (!skipDuplicates) {
                    throw new BizException(ErrorCode.DUPLICATE_RESOURCE,
                            "存在已录入的词条，且 skipDuplicates=false，整批未导入");
                }
                skipped++;
                continue;
            }
            SensitiveWord row = new SensitiveWord();
            row.setWord(entry.getValue());
            row.setNormalizedWord(entry.getKey());
            row.setCategory(category);
            row.setMatchMode(matchMode);
            row.setIsActive(1);
            row.setSource(SensitiveWord.SOURCE_IMPORT);
            row.setRemark(remark);
            row.setCreatedBy(operatorId);
            row.setUpdatedBy(operatorId);
            pending.add(row);
        }

        int imported = 0;
        for (SensitiveWord row : pending) {
            try {
                sensitiveWordMapper.insert(row);
                imported++;
            } catch (DuplicateKeyException e) {
                // 预检之后、插入之前被并发写进来的词：计入 skipped 而不是整批失败
                skipped++;
            }
        }

        long version = baseVersion;
        if (imported > 0) {
            // 关键：整个批次只递增一次版本号、只写一条审计、只广播一次。
            // 若把 bumpVersion 放进插入循环，导入 500 条会产生 500 个版本与 500 次广播。
            version = bumpVersion(baseVersion);
            audit(operatorId, ModerationAction.SENSITIVE_WORD_BATCH_IMPORT, 0L,
                    "imported=" + imported + ", skipped=" + skipped
                            + ", category=" + category + ", matchMode=" + matchMode);
            publishAfterCommit(version, ModerationAction.SENSITIVE_WORD_BATCH_IMPORT);
            log.info("敏感词批量导入: imported={}, skipped={}, operatorId={}, version={}",
                    imported, skipped, operatorId, version);
        }
        return new SensitiveWordBatchImportResponse(submitted.size(), imported, skipped, version);
    }

    @Override
    @Transactional
    public SensitiveWordBatchStatusResponse batchStatus(Long operatorId, SensitiveWordBatchStatusRequest request) {
        long baseVersion = lockVersion();
        boolean active = Boolean.TRUE.equals(request.active());
        String reason = trimToNull(request.reason());
        // 去重但保持顺序；null 直接丢弃（不因为一个脏 ID 让整批失败）
        Set<Long> ids = new LinkedHashSet<>();
        for (Long id : request.ids()) {
            if (id != null) {
                ids.add(id);
            }
        }

        int updated = 0;
        for (Long id : ids) {
            updated += sensitiveWordMapper.updateActiveById(id, active ? 1 : 0, operatorId);
        }

        long version = baseVersion;
        if (updated > 0) {
            version = bumpVersion(baseVersion);
            String action = active
                    ? ModerationAction.SENSITIVE_WORD_ACTIVATE
                    : ModerationAction.SENSITIVE_WORD_DEACTIVATE;
            audit(operatorId, action, 0L,
                    "batch, requested=" + ids.size() + ", updated=" + updated + ", active=" + (active ? 1 : 0)
                            + (reason == null ? "" : ", reason=" + truncate(reason, MAX_DETAIL_EXTRA)));
            publishAfterCommit(version, action);
            log.info("敏感词批量启停: requested={}, updated={}, active={}, operatorId={}, version={}",
                    ids.size(), updated, active, operatorId, version);
        }
        return new SensitiveWordBatchStatusResponse(ids.size(), updated, version);
    }

    // ===== 读：试词、巡检、手动重载 =====

    /**
     * 管理员试词。
     *
     * <p><b>为什么不用本机内核作答</b>：本机内核的版本可能落后于数据库（刚改完词还没对账、
     * 实例刚重启、Redis 丢包）。若用它回答「这段文本会不会被拦」，管理员会拿到
     * 「刚加的违规词显示放行」这种致命误判——而这正是他要验证的那件事。
     * 因此这里现编一台<b>探针内核</b>：静态基线（{@code stellar.moderation.sensitive-words}）
     * ∪ 数据库当前启用词条，版本号取数据库版本。答案因此只取决于「词库配置」，
     * 与任何实例的新鲜度无关，也不会因为一次诊断而改动生产匹配路径（无副作用）。
     *
     * <p>本机是否已追平，看 {@code /status} 的 {@code dbVersion} 与 {@code localMatcherVersion}。
     */
    @Override
    @Transactional(readOnly = true)
    public SensitiveWordDryRunResponse dryRun(String text) {
        // 只读诊断：不落库、不打日志、不进指标标签（样本往往就是真实违规内容）
        long dbVersion = readVersion();
        List<SensitiveWord> rules = sensitiveWordMapper.selectActiveRules();
        SensitiveWordMatcher probe = new SensitiveWordMatcher(staticBaseline);
        // 版本 0 + force=true：探针没有版本概念，同版本也必须装进去
        probe.updateDynamicRules(toRules(rules), 0L, true);

        boolean hit = probe.contains(text);
        return new SensitiveWordDryRunResponse(hit, probe.effectiveWordCount(), dbVersion,
                hit ? matchedCategories(text, rules) : List.of());
    }

    @Override
    @Transactional(readOnly = true)
    public SensitiveWordLexiconStatusResponse status() {
        return buildStatus();
    }

    @Override
    @Transactional
    public SensitiveWordLexiconStatusResponse reload(Long operatorId) {
        // ① 本机强制重建（事务内读，读的仍是已提交的词表；版本号没变也重建自动机）
        SensitiveWordSyncCoordinator coordinator = coordinatorProvider.getIfAvailable();
        if (coordinator != null) {
            coordinator.forceSync();
        }
        // ② 写审计：手动重载没有单一目标，按约定落 target_type=SENSITIVE_WORD、target_id=0
        long version = readVersion();
        audit(operatorId, ModerationAction.SENSITIVE_WORD_RELOAD, 0L, "reload, dbVersion=" + version);
        // ③ 广播当前版本（提交后执行；Redis 故障由发布器自己吞掉）
        AfterCommitExecutor.run("sensitive-word-manual-reload", () -> {
            SensitiveWordSyncPublisher publisher = publisherProvider.getIfAvailable();
            if (publisher != null) {
                publisher.publishReloadSignal(version, ModerationAction.SENSITIVE_WORD_RELOAD);
            }
        });
        log.info("敏感词手动重载: operatorId={}, version={}", operatorId, version);
        return buildStatus();
    }

    // ===== 读：快照（内部 RPC 与本地 Supplier 共用） =====

    @Override
    @Transactional(readOnly = true)
    public SensitiveWordSnapshot snapshot(long afterVersion) {
        return doSnapshot(afterVersion);
    }

    /**
     * 本地 {@code SensitiveWordSnapshotSupplier} 实现：治理服务自己也是词库的消费方。
     *
     * <p>独立标注 {@code @Transactional(readOnly = true)} 而不是调用 {@link #snapshot}：
     * 同类自调用不走代理，注解会失效，两条 SELECT 就会各自开事务、各自建 ReadView，
     * 「版本号与词条同源」的保证随之消失。
     */
    @Override
    @Transactional(readOnly = true)
    public Optional<SensitiveWordSnapshot> fetchIfUpdated(long currentVersion) {
        return Optional.of(doSnapshot(currentVersion));
    }

    private SensitiveWordSnapshot doSnapshot(long afterVersion) {
        Long rawVersion = sensitiveWordMetaMapper.selectVersion();
        LocalDateTime updatedAt = sensitiveWordMetaMapper.selectUpdatedAt();
        if (rawVersion == null) {
            // 版本表缺行（非迁移路径部署）：无法证明「无变化」，一律返回全量。
            // 消费端拿到 version=0 且 changed=true 时会走「同版本强制重建」，首份词表照样装得进去。
            return new SensitiveWordSnapshot(0L, updatedAt, true,
                    toEntries(sensitiveWordMapper.selectActiveRules()));
        }
        long currentVersion = rawVersion;
        if (afterVersion >= 0 && currentVersion <= afterVersion) {
            // 周期对账的常态：只读单行版本表就返回，不扫词条表
            return SensitiveWordSnapshot.unchanged(currentVersion, updatedAt);
        }
        return new SensitiveWordSnapshot(currentVersion, updatedAt, true,
                toEntries(sensitiveWordMapper.selectActiveRules()));
    }

    // ===== 内部：版本号与提交后副作用 =====

    /** 写事务的第一条 SQL：拿 {@code meta(id=1)} 排他行锁，返回当前版本（缺行按 0） */
    private long lockVersion() {
        Long locked = sensitiveWordMetaMapper.selectVersionForUpdate();
        return locked == null ? 0L : locked;
    }

    private long readVersion() {
        Long raw = sensitiveWordMetaMapper.selectVersion();
        return raw == null ? 0L : raw;
    }

    /** 版本号 {@code +1}；元数据缺行时自愈插入 */
    private long bumpVersion(long baseVersion) {
        long next = baseVersion + 1L;
        if (sensitiveWordMetaMapper.incrementVersion() == 0) {
            sensitiveWordMetaMapper.insertVersion(next);
        }
        return next;
    }

    /**
     * 提交后：先让本机内核生效，再广播给全站。
     *
     * <p>顺序不能反——管理员改完词立刻调 {@code /test} 时必须看到新词库，等 Redis 回环
     * 会引入一段「刚加的词拦不住」的窗口。快照在<b>事务内</b>构造，因此它的版本号与词条
     * 必然同源。
     */
    private void publishAfterCommit(long version, String action) {
        SensitiveWordSnapshot snapshot = new SensitiveWordSnapshot(version, LocalDateTime.now(clock), true,
                toEntries(sensitiveWordMapper.selectActiveRules()));
        AfterCommitExecutor.run("sensitive-word-reload", () -> {
            SensitiveWordSyncCoordinator coordinator = coordinatorProvider.getIfAvailable();
            if (coordinator != null) {
                coordinator.applySnapshot(snapshot);
            }
            SensitiveWordSyncPublisher publisher = publisherProvider.getIfAvailable();
            if (publisher != null) {
                publisher.publishReloadSignal(version, action);
            }
        });
    }

    private SensitiveWordLexiconStatusResponse buildStatus() {
        Long rawVersion = sensitiveWordMetaMapper.selectVersion();
        LocalDateTime updatedAt = sensitiveWordMetaMapper.selectUpdatedAt();
        return new SensitiveWordLexiconStatusResponse(
                rawVersion == null ? 0L : rawVersion,
                matcher.dynamicVersion(),
                (int) sensitiveWordMapper.countByActive(1),
                (int) sensitiveWordMapper.countByActive(0),
                matcher.staticWordCount(),
                matcher.effectiveWordCount(),
                isRedisSyncActive(),
                updatedAt);
    }

    /**
     * Redis 广播通道是否真的生效。
     *
     * <p>判定依据是「发布器实际装配成了哪个实现」，而不是配置字面值：配置写着
     * {@code stellar.redis.enabled=true} 但 Redis 客户端类缺失时会降级成 Noop，
     * 那时 {@code /status} 必须如实说「没走 Redis」。
     */
    private boolean isRedisSyncActive() {
        return publisherProvider.getIfAvailable() instanceof RedisSensitiveWordSyncPublisher;
    }

    // ===== 内部：试词分类归因 =====

    /**
     * 命中分类归因：按分类各编译一台临时自动机分别试，最多 6 次。
     *
     * <p>为什么要重新编译而不是复用探针内核：探针只回答「命中/未命中」，
     * 不保留「命中的是哪条规则」，更不保留分类（分类只存在于库里，不下发）。
     * 管理员调词时需要知道「是广告词还是辱骂词导致的误杀」，这个信息只能在治理侧算。
     *
     * <p>静态基线的命中不参与归因：静态词条没有分类，硬凑一个 {@code STATIC} 伪分类
     * 只会让前端多一个不存在的筛选项。因此 {@code matchedCategories} 可能为空而
     * {@code hit=true}——那说明命中来自环境变量基线。
     */
    private List<String> matchedCategories(String text, List<SensitiveWord> rules) {
        if (rules.isEmpty()) {
            return List.of();
        }
        Map<String, List<SensitiveWordRule>> byCategory = new LinkedHashMap<>();
        for (SensitiveWord row : rules) {
            String category = SensitiveWordConstants.canonicalCategory(row.getCategory());
            if (category == null) {
                category = SensitiveWordConstants.CATEGORY_OTHER;
            }
            SensitiveWordRule rule;
            try {
                rule = new SensitiveWordRule(row.getNormalizedWord(), MatchMode.fromCode(row.getMatchMode()));
            } catch (RuntimeException e) {
                // 单条脏行（归一化后为空）不影响试词结论
                continue;
            }
            byCategory.computeIfAbsent(category, key -> new ArrayList<>()).add(rule);
        }
        List<String> matched = new ArrayList<>();
        for (String category : SensitiveWordConstants.CATEGORIES) {
            List<SensitiveWordRule> rulesOfCategory = byCategory.get(category);
            if (rulesOfCategory == null || rulesOfCategory.isEmpty()) {
                continue;
            }
            SensitiveWordMatcher probe = new SensitiveWordMatcher("");
            // 版本 0 + force=true：临时内核没有版本概念，同版本也必须装进去
            probe.updateDynamicRules(rulesOfCategory, 0L, true);
            if (probe.contains(text)) {
                matched.add(category);
            }
        }
        return List.copyOf(matched);
    }

    /** 库行 → 内核规则；单条脏行跳过（一条坏数据不该让整份规则集失败） */
    private static List<SensitiveWordRule> toRules(List<SensitiveWord> rows) {
        List<SensitiveWordRule> rules = new ArrayList<>(rows.size());
        for (SensitiveWord row : rows) {
            try {
                rules.add(new SensitiveWordRule(row.getNormalizedWord(), MatchMode.fromCode(row.getMatchMode())));
            } catch (RuntimeException e) {
                continue;
            }
        }
        return List.copyOf(rules);
    }

    // ===== 内部：转换与校验 =====

    private static List<SensitiveWordEntry> toEntries(List<SensitiveWord> rows) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        List<SensitiveWordEntry> entries = new ArrayList<>(rows.size());
        int skipped = 0;
        for (SensitiveWord row : rows) {
            if (row == null) {
                skipped++;
                continue;
            }
            try {
                entries.add(SensitiveWordConverter.toEntry(row));
            } catch (RuntimeException e) {
                // 一条坏行（归一化后为空）不该让整份快照失败，否则全站词库会永远停在旧版本
                skipped++;
            }
        }
        if (skipped > 0) {
            log.warn("词库快照中有 {} 条词条无法解析，已跳过（其余 {} 条正常下发）", skipped, entries.size());
        }
        return List.copyOf(entries);
    }

    private SensitiveWord requireRow(Long id) {
        SensitiveWord row = id == null ? null : sensitiveWordMapper.selectById(id);
        if (row == null) {
            throw notFound();
        }
        return row;
    }

    private static BizException notFound() {
        return new BizException(ErrorCode.NOT_FOUND, "敏感词不存在");
    }

    private static BizException duplicate() {
        return new BizException(ErrorCode.DUPLICATE_RESOURCE, "该词条（归一化后）已存在");
    }

    /**
     * 词条校验的唯一真值：返回 trim 后的合法原文，不合法返回 {@code null}。
     *
     * <p>「原文长度」与「归一化后长度」都要查：NFKC 会把部分兼容字符展开成多个字符
     * （{@code "㍿"} → 4 个字符），只查原文会放过「归一化后超出列宽」的输入，
     * 让它在 INSERT 时抛 500 而不是 400。
     */
    private static String tryRequireWord(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.length() > SensitiveWordConstants.MAX_WORD_LENGTH) {
            return null;
        }
        String normalized = SensitiveWordNormalizer.normalizeWord(trimmed);
        if (normalized.isEmpty() || normalized.length() > SensitiveWordConstants.MAX_WORD_LENGTH) {
            return null;
        }
        return trimmed;
    }

    private static String requireWord(String raw) {
        String word = tryRequireWord(raw);
        if (word == null) {
            throw new BizException(ErrorCode.VALIDATION_FAILED,
                    "词条不能为空，且原文与归一化后都不能超过 "
                            + SensitiveWordConstants.MAX_WORD_LENGTH + " 个字符");
        }
        return word;
    }

    private static String canonicalCategoryOrDefault(String raw, String fallback) {
        if (!StringUtils.hasText(raw)) {
            return fallback;
        }
        String canonical = SensitiveWordConstants.canonicalCategory(raw);
        if (canonical == null) {
            throw new BizException(ErrorCode.VALIDATION_FAILED,
                    "分类不合法，可选：" + String.join(" / ", SensitiveWordConstants.CATEGORIES));
        }
        return canonical;
    }

    private static String canonicalMatchModeOrDefault(String raw, String fallback) {
        if (!StringUtils.hasText(raw)) {
            return fallback;
        }
        String canonical = SensitiveWordConstants.canonicalMatchMode(raw);
        if (canonical == null) {
            throw new BizException(ErrorCode.VALIDATION_FAILED,
                    "匹配模式不合法，可选：" + String.join(" / ", SensitiveWordConstants.MATCH_MODES));
        }
        return canonical;
    }

    private static String trimToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }

    /**
     * 审计 {@code detail}：<b>只写结构化定位信息，绝不写词条原文</b>。
     *
     * <p>{@code t_moderation_log} 可以通过 {@code /api/admin/logs/export} 导出成 CSV/JSONL，
     * 一旦把词条拼进 detail，整张敏感词表就顺着日志导出功能流到了运维笔记本上。
     * 管理员需要看具体词条时按 {@code targetId} 跳转后台详情，或查 {@code t_sensitive_word}。
     *
     * <p>{@code wordLen} 是刻意保留的：排查「为什么拦不住」时长度往往是关键线索
     * （例如全角字符归一化后变短），而长度本身不足以还原词条。
     */
    private static String detailOf(SensitiveWord row, Boolean active, String extraReason) {
        StringBuilder detail = new StringBuilder(96);
        detail.append("wordLen=").append(row.getWord() == null ? 0 : row.getWord().length());
        detail.append(", category=").append(row.getCategory());
        detail.append(", matchMode=").append(row.getMatchMode());
        boolean effectiveActive = active != null ? active : SensitiveWordConverter.isActive(row);
        detail.append(", active=").append(effectiveActive ? 1 : 0);
        if (StringUtils.hasText(row.getSource())) {
            detail.append(", source=").append(row.getSource());
        }
        if (StringUtils.hasText(row.getRemark())) {
            detail.append(", remark=").append(truncate(row.getRemark().trim(), MAX_DETAIL_EXTRA));
        }
        if (StringUtils.hasText(extraReason)) {
            detail.append(", reason=").append(truncate(extraReason.trim(), MAX_DETAIL_EXTRA));
        }
        return detail.toString();
    }

    private void audit(Long operatorId, String action, Long targetId, String detail) {
        // 与业务动作同事务：写审计失败则整个动作回滚（严格审计优先）
        moderationLogService.record(operatorId, action, ModerationTargetType.SENSITIVE_WORD, targetId, detail);
    }
}
