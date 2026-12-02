package com.stellarloft.moderation.api;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link ModerationTargetHandler#adminRefs(Collection)} 默认实现的契约：
 * 批量预检按「缺失键 = 目标已删除」处理，因此 NOT_FOUND 必须静默跳过而非炸整批。
 */
class ModerationTargetHandlerTest {

    private static ModerationTargetHandler handlerWith(Long boomId) {
        return new ModerationTargetHandler() {
            @Override
            public String targetType() {
                return ReportTargetType.POST;
            }

            @Override
            public TargetSnapshot snapshot(Long targetId, Long reporterId) {
                throw new UnsupportedOperationException();
            }

            @Override
            public AdminTargetRef adminRef(Long targetId) {
                if (targetId.equals(boomId)) {
                    throw new BizException(ErrorCode.NOT_FOUND, "目标不存在");
                }
                return new AdminTargetRef(targetId, 7L, "标题", "PUBLISHED",
                        null, null, null, null);
            }
        };
    }

    @Test
    void defaultAdminRefsSkipsMissingTargetsAndDeduplicates() {
        Map<Long, ModerationTargetHandler.AdminTargetRef> refs =
                handlerWith(99L).adminRefs(Arrays.asList(1L, 99L, 1L, null, 2L));

        // 缺失目标不进结果；重复与 null 入参跳过；保持首次出现的顺序
        assertThat(refs).containsOnlyKeys(1L, 2L);
        assertThat(refs.get(1L).authorId()).isEqualTo(7L);
        assertThat(refs.get(2L).id()).isEqualTo(2L);
    }

    @Test
    void defaultAdminRefsToleratesEmptyInput() {
        assertThat(handlerWith(1L).adminRefs(null)).isEmpty();
        assertThat(handlerWith(1L).adminRefs(List.of())).isEmpty();
    }

    @Test
    void defaultAdminRefsPropagatesNonNotFoundFailures() {
        ModerationTargetHandler handler = new ModerationTargetHandler() {
            @Override
            public String targetType() {
                return ReportTargetType.POST;
            }

            @Override
            public TargetSnapshot snapshot(Long targetId, Long reporterId) {
                throw new UnsupportedOperationException();
            }

            @Override
            public AdminTargetRef adminRef(Long targetId) {
                throw new BizException(ErrorCode.INTERNAL_ERROR, "下游不可用");
            }
        };

        // 远端不可用等非 20004 异常必须上抛（fail-closed），绝不降级为空 Map 误放行
        assertThatThrownBy(() -> handler.adminRefs(List.of(1L)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.INTERNAL_ERROR);
    }
}
