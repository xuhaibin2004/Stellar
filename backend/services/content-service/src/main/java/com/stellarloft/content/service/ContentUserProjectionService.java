package com.stellarloft.content.service;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.content.converter.ContentUserProjectionConverter;
import com.stellarloft.content.entity.ContentUserProjection;
import com.stellarloft.content.map.ContentUserProjectionMapper;
import com.stellarloft.content.vo.UserProjectionView;
import com.stellarloft.identity.api.UserProfileSyncedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

/**
 * 用户投影同步服务：content 域唯一的投影写入口。
 *
 * <p>幂等由两层保证：外层 {@code InboxGuard} 按 eventId 去重；内层 {@code version}
 * 条件更新防止乱序事件把新状态覆盖回旧状态（例如「解封」先到、「封禁」后到）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ContentUserProjectionService {

    private static final Set<String> ALLOWED_STATUSES = Set.of("ACTIVE", "DISABLED", "BANNED");

    private final ContentUserProjectionMapper projectionMapper;

    @Transactional
    public void apply(UserProfileSyncedEvent event) {
        if (event == null || event.userId() == null || event.userId() <= 0) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "投影事件缺少 userId");
        }
        if (!StringUtils.hasText(event.status()) || !ALLOWED_STATUSES.contains(event.status())) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "投影事件 status 非法");
        }
        if (event.version() <= 0) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "投影事件 version 非法");
        }
        ContentUserProjection projection = new ContentUserProjection();
        projection.setUserId(event.userId());
        projection.setUsername(event.username());
        projection.setNickname(event.nickname());
        projection.setAvatarUrl(event.avatarUrl());
        projection.setRole(event.role());
        projection.setStatus(event.status());
        projection.setDeleted(event.deleted() ? 1 : 0);
        projection.setVersion(event.version());
        projection.setUpdatedAt(LocalDateTime.now());

        projectionMapper.insertIfAbsent(projection);
        int updated = projectionMapper.updateIfNewer(projection);
        log.debug("用户投影同步: userId={}, version={}, status={}, deleted={}, insertedOrUpdated={}",
                event.userId(), event.version(), event.status(), event.deleted(), updated);
    }

    /** 运维对账：返回投影表当前快照（只读，供与 identity 对比缺失 / 过期行） */
    @Transactional(readOnly = true)
    public List<UserProjectionView> snapshot(int limit) {
        return ContentUserProjectionConverter.toViews(
                projectionMapper.selectAll(Math.max(1, Math.min(limit, 1000))));
    }
}
