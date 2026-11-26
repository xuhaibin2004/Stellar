package com.stellarloft.governance.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.governance.converter.ModerationLogConverter;
import com.stellarloft.governance.vo.AdminLogItem;
import com.stellarloft.governance.entity.ModerationLog;
import com.stellarloft.governance.map.ModerationLogMapper;
import com.stellarloft.governance.service.ModerationLogService;
import com.stellarloft.moderation.api.ModerationAction;
import com.stellarloft.moderation.api.SystemOperator;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.governance.client.UserFacade;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 审计日志实现。
 *
 * <p>record 不自带 @Transactional：它必须加入调用方（处置 / 处罚 / 举报处理）的事务，
 * 这样「写日志失败 → 业务动作回滚」才成立。若独立开事务就失去了严格审计的意义。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ModerationLogServiceImpl implements ModerationLogService {

    /** detail 长度上限（与 t_moderation_log.detail VARCHAR(500) 对齐） */
    public static final int MAX_DETAIL_LENGTH = 500;

    private final ModerationLogMapper moderationLogMapper;
    private final UserFacade userService;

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
    public PageResult<AdminLogItem> adminPage(String action, Long operatorId, int page, int pageSize) {
        LambdaQueryWrapper<ModerationLog> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(ModerationLog::getStatus, "SUCCESS");
        List<String> actions = ModerationAction.resolveFilter(action);
        if (!actions.isEmpty()) {
            wrapper.in(ModerationLog::getAction, actions);
        }
        if (operatorId != null) {
            wrapper.eq(ModerationLog::getOperatorId, operatorId);
        }
        wrapper.orderByDesc(ModerationLog::getCreatedAt).orderByDesc(ModerationLog::getId);
        Page<ModerationLog> result = moderationLogMapper.selectPage(new Page<>(page, pageSize), wrapper);

        // 一次批量取操作人摘要（禁止 N+1）。系统操作人（约定 ID 0）不是真实用户，
        // 反查必定落空还会多一次无谓 RPC，直接排除；展示层会把它渲染成「系统自动」。
        List<Long> operatorIds = result.getRecords().stream()
                .map(ModerationLog::getOperatorId)
                .filter(Objects::nonNull)
                .filter(id -> !SystemOperator.isSystem(id))
                .distinct()
                .toList();
        Map<Long, UserBrief> operators = operatorIds.isEmpty() ? Map.of() : userService.findBriefs(operatorIds);
        List<AdminLogItem> items = result.getRecords().stream()
                .map(row -> ModerationLogConverter.toAdminItem(row, operators.get(row.getOperatorId())))
                .toList();
        return new PageResult<>(items, (int) result.getTotal(), (int) result.getCurrent(), (int) result.getSize());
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
