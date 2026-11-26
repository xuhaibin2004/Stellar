package com.stellarloft.common.remote;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.moderation.api.ModerationTargetHandler;
import com.stellarloft.moderation.api.ReportTargetType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ModerationTargetDispatcherTest {

    @Test
    void dispatchesRegisteredHandlerByTargetType() {
        ModerationTargetHandler userHandler = handler(ReportTargetType.USER);
        ModerationTargetDispatcher dispatcher = new ModerationTargetDispatcher(List.of(userHandler));

        assertThat(dispatcher.of(ReportTargetType.USER)).isSameAs(userHandler);
    }

    @Test
    void rejectsUnknownOrUnsupportedTargetType() {
        ModerationTargetDispatcher dispatcher = new ModerationTargetDispatcher(List.of(handler(ReportTargetType.USER)));

        assertThatThrownBy(() -> dispatcher.of(ReportTargetType.POST))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
    }

    @Test
    void rejectsDuplicateTargetTypeAtConstruction() {
        assertThatThrownBy(() -> new ModerationTargetDispatcher(List.of(
                handler(ReportTargetType.USER),
                handler(ReportTargetType.USER))))
                .isInstanceOf(IllegalStateException.class);
    }

    private static ModerationTargetHandler handler(String type) {
        return new ModerationTargetHandler() {
            @Override
            public String targetType() {
                return type;
            }

            @Override
            public TargetSnapshot snapshot(Long targetId, Long reporterId) {
                return new TargetSnapshot(1L, "title", null);
            }
        };
    }
}
