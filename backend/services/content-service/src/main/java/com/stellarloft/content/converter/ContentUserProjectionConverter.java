package com.stellarloft.content.converter;

import com.stellarloft.content.entity.ContentUserProjection;
import com.stellarloft.content.vo.UserProjectionView;

import java.util.List;

/**
 * {@link ContentUserProjection} 的 Entity → VO 转换。
 *
 * <p>投影行只用于运维对账，但它仍然是实体：按本仓分层门禁，实体不得直接作为接口返回值，
 * 否则 {@code map} 层以外的代码会开始依赖表结构。
 */
public final class ContentUserProjectionConverter {

    private ContentUserProjectionConverter() {
    }

    public static UserProjectionView toView(ContentUserProjection projection) {
        return new UserProjectionView(
                projection.getUserId(),
                projection.getUsername(),
                projection.getNickname(),
                projection.getAvatarUrl(),
                projection.getRole(),
                projection.getStatus(),
                projection.getDeleted(),
                projection.getVersion(),
                projection.getUpdatedAt());
    }

    public static List<UserProjectionView> toViews(List<ContentUserProjection> rows) {
        return rows.stream().map(ContentUserProjectionConverter::toView).toList();
    }
}
