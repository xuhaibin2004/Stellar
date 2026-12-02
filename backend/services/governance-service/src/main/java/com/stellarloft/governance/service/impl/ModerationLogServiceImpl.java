package com.stellarloft.governance.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.governance.converter.ModerationLogConverter;
import com.stellarloft.governance.dto.AdminLogQuery;
import com.stellarloft.governance.vo.AdminLogItem;
import com.stellarloft.governance.entity.ModerationLog;
import com.stellarloft.governance.map.ModerationLogMapper;
import com.stellarloft.governance.service.ModerationLogService;
import com.stellarloft.moderation.api.ModerationAction;
import com.stellarloft.moderation.api.ModerationTargetType;
import com.stellarloft.moderation.api.SystemOperator;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.governance.client.UserFacade;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 审计日志实现。
 *
 * <p>record 不自带 @Transactional：它必须加入调用方（处置 / 处罚 / 举报处理）的事务，
 * 这样「写日志失败 → 业务动作回滚」才成立。若独立开事务就失去了严格审计的意义。
 * （导出取证 {@link #recordExportAudit} 是唯一例外：GET 只读请求链路上的独立写审计，
 * 必须 REQUIRES_NEW 开非只读短事务切回写池。）
 */
@Slf4j
@Service
public class ModerationLogServiceImpl implements ModerationLogService {

    /** detail 长度上限（与 t_moderation_log.detail VARCHAR(500) 对齐） */
    public static final int MAX_DETAIL_LENGTH = 500;

    /** 导出时间窗缺省回溯天数（未传 from/to 时） */
    private static final int DEFAULT_EXPORT_WINDOW_DAYS = 30;
    /** 导出时间窗跨度上限，超出直接 400，防跨年全表导出拖死数据库 */
    private static final int MAX_EXPORT_WINDOW_DAYS = 90;

    private final ModerationLogMapper moderationLogMapper;
    private final UserFacade userService;
    private final Clock clock;

    @Autowired
    public ModerationLogServiceImpl(ModerationLogMapper moderationLogMapper, UserFacade userService) {
        this(moderationLogMapper, userService, Clock.system(ZoneId.of("Asia/Shanghai")));
    }

    ModerationLogServiceImpl(ModerationLogMapper moderationLogMapper, UserFacade userService, Clock clock) {
        this.moderationLogMapper = moderationLogMapper;
        this.userService = userService;
        this.clock = clock;
    }

    @Override
    public void record(Long operatorId, String action, String targetType, Long targetId, String detail) {
        ModerationLog row = new ModerationLog();
        row.setOperatorId(operatorId);
        row.setAction(action);
        row.setTargetType(targetType);
        row.setTargetId(targetId);
        row.setDetail(normalizeDetail(detail));
        row.setStatus("SUCCESS");
        moderationLogMapper.insert(row);
        // 管理动作 INFO：只记定位信息，不打印正文与用户隐私
        log.info("治理动作: operatorId={}, action={}, targetType={}, targetId={}",
                operatorId, action, targetType, targetId);
    }

    @Override
    public Long begin(Long operatorId, String action, String targetType, Long targetId, String detail) {
        ModerationLog row = new ModerationLog();
        row.setOperatorId(operatorId);
        row.setAction(action);
        row.setTargetType(targetType);
        row.setTargetId(targetId);
        row.setDetail(normalizeDetail(detail));
        row.setStatus("PENDING");
        moderationLogMapper.insert(row);
        return row.getId();
    }

    @Override
    public void markSuccess(Long id) {
        moderationLogMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ModerationLog>()
                .eq(ModerationLog::getId, id)
                .set(ModerationLog::getStatus, "SUCCESS")
                .set(ModerationLog::getError, null));
    }

    @Override
    public void markSuccess(Long id, String detail) {
        moderationLogMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ModerationLog>()
                .eq(ModerationLog::getId, id)
                .set(ModerationLog::getStatus, "SUCCESS")
                .set(ModerationLog::getError, null)
                .set(ModerationLog::getDetail, normalizeDetail(detail)));
    }

    @Override
    public void markFailed(Long id, String error) {
        moderationLogMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ModerationLog>()
                .eq(ModerationLog::getId, id)
                .set(ModerationLog::getStatus, "FAILED")
                .set(ModerationLog::getError, normalizeError(error)));
    }

    @Override
    public void markUnknown(Long id, String error) {
        moderationLogMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ModerationLog>()
                .eq(ModerationLog::getId, id)
                .set(ModerationLog::getStatus, "UNKNOWN")
                .set(ModerationLog::getError, normalizeError(error)));
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<AdminLogItem> adminPage(AdminLogQuery query, int page, int pageSize) {
        LambdaQueryWrapper<ModerationLog> wrapper = filterWrapper(query);
        wrapper.orderByDesc(ModerationLog::getCreatedAt).orderByDesc(ModerationLog::getId);
        Page<ModerationLog> result = moderationLogMapper.selectPage(new Page<>(page, pageSize), wrapper);

        return new PageResult<>(toItems(result.getRecords()), (int) result.getTotal(),
                (int) result.getCurrent(), (int) result.getSize());
    }

    @Override
    @Transactional(readOnly = true)
    public long countForExport(AdminLogQuery query) {
        return moderationLogMapper.selectCount(exportWrapper(query));
    }

    @Override
    @Transactional(readOnly = true)
    public List<AdminLogItem> exportBatch(AdminLogQuery query, Long lastIdExclusive, int limit) {
        LambdaQueryWrapper<ModerationLog> wrapper = exportWrapper(query);
        if (lastIdExclusive != null) {
            wrapper.lt(ModerationLog::getId, lastIdExclusive);
        }
        wrapper.orderByDesc(ModerationLog::getId)
                // 游标分批：批大小是服务内部常量，无注入面
                .last("LIMIT " + limit);
        List<ModerationLog> rows = moderationLogMapper.selectList(wrapper);
        return toItems(rows);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordExportAudit(Long operatorId, String detail) {
        // GET 请求线程默认路由只读池；显式非只读短事务（REQUIRES_NEW）切回写池落审计行
        record(operatorId, ModerationAction.ADMIN_LOG_EXPORT, ModerationTargetType.LOG, 0L, detail);
    }

    private LambdaQueryWrapper<ModerationLog> filterWrapper(AdminLogQuery query) {
        LambdaQueryWrapper<ModerationLog> wrapper = new LambdaQueryWrapper<>();
        List<String> actions = ModerationAction.resolveFilter(query.action());
        if (!actions.isEmpty()) {
            wrapper.in(ModerationLog::getAction, actions);
        }
        if (query.operatorId() != null) {
            wrapper.eq(ModerationLog::getOperatorId, query.operatorId());
        }
        if (query.targetType() != null) {
            wrapper.eq(ModerationLog::getTargetType, query.targetType());
        }
        if (query.targetId() != null) {
            wrapper.eq(ModerationLog::getTargetId, query.targetId());
        }
        if (!AdminLogQuery.STATUS_ALL.equals(query.status())) {
            wrapper.eq(ModerationLog::getStatus, query.status());
        }
        if (query.from() != null) {
            wrapper.ge(ModerationLog::getCreatedAt, query.from());
        }
        if (query.to() != null) {
            wrapper.le(ModerationLog::getCreatedAt, query.to());
        }
        return wrapper;
    }

    /** 导出统一走规范化时间窗（缺省近 30 天、跨度 ≤90 天），与 countForExport / exportBatch 恒一致 */
    private LambdaQueryWrapper<ModerationLog> exportWrapper(AdminLogQuery query) {
        LocalDateTime effectiveTo = query.to() != null ? query.to() : LocalDateTime.now(clock);
        LocalDateTime effectiveFrom = query.from() != null
                ? query.from()
                : effectiveTo.minusDays(DEFAULT_EXPORT_WINDOW_DAYS);
        if (effectiveFrom.plusDays(MAX_EXPORT_WINDOW_DAYS).isBefore(effectiveTo)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED,
                    "导出时间跨度不得超过 " + MAX_EXPORT_WINDOW_DAYS + " 天，请缩小时间范围分批导出");
        }
        return filterWrapper(new AdminLogQuery(query.action(), query.operatorId(), query.targetType(),
                query.targetId(), query.status(), effectiveFrom, effectiveTo));
    }

    private List<AdminLogItem> toItems(List<ModerationLog> rows) {
        // 一次批量取操作人摘要（禁止 N+1）。系统操作人（约定 ID 0）不是真实用户，
        // 反查必定落空还会多一次无谓 RPC，直接排除；展示层会把它渲染成「系统自动」。
        List<Long> operatorIds = rows.stream()
                .map(ModerationLog::getOperatorId)
                .filter(Objects::nonNull)
                .filter(id -> !SystemOperator.isSystem(id))
                .distinct()
                .toList();
        Map<Long, UserBrief> operators = operatorIds.isEmpty() ? Map.of() : userService.findBriefs(operatorIds);
        return rows.stream()
                .map(row -> ModerationLogConverter.toAdminItem(row, operators.get(row.getOperatorId())))
                .toList();
    }

    private static String normalizeDetail(String detail) {
        if (!StringUtils.hasText(detail)) {
            return null;
        }
        String trimmed = detail.trim();
        return trimmed.length() > MAX_DETAIL_LENGTH ? trimmed.substring(0, MAX_DETAIL_LENGTH) : trimmed;
    }

    private static String normalizeError(String error) {
        if (error == null) {
            return null;
        }
        String trimmed = error.trim();
        return trimmed.length() <= 255 ? trimmed : trimmed.substring(0, 255);
    }
}
