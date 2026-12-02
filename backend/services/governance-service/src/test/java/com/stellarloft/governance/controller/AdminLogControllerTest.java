package com.stellarloft.governance.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.governance.dto.AdminLogQuery;
import com.stellarloft.governance.service.ModerationLogService;
import com.stellarloft.governance.vo.AdminLogItem;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 后台日志筛选参数约束。
 *
 * <p>回归点一：{@code operatorId} 原本标注 {@code @Positive}（>0），而到期自动解封 / 解禁
 * 写入的操作人是约定的 {@code 0}——那样管理员就永远筛不出系统自动解除的记录。
 *
 * <p>回归点二：日志 target_type 已实际写入 BOARD / TAG / ANNOUNCEMENT，
 * 按 target 筛选必须放行这些「不可举报」目标（校验走 ModerationTargetType 全集）。
 */
class AdminLogControllerTest {

    private static final LocalDateTime FROM = LocalDateTime.of(2026, 11, 1, 0, 0);
    private static final LocalDateTime TO = LocalDateTime.of(2026, 11, 29, 12, 0);

    private final ModerationLogService service = mock(ModerationLogService.class);
    private final AdminLogController controller = new AdminLogController(service, new ObjectMapper());

    @Test
    void operatorIdAcceptsZeroSoSystemActionsCanBeFiltered() throws Exception {
        Parameter parameter = operatorIdParameter();
        assertThat(parameter.getAnnotation(Min.class)).isNotNull();
        assertThat(parameter.getAnnotation(Min.class).value()).isZero();
        assertThat(parameter.getAnnotation(Positive.class)).isNull();
    }

    @Test
    void zeroOperatorIdAndLegacyFiltersArePassedThroughToTheQuery() {
        when(service.adminPage(any(), anyInt(), anyInt()))
                .thenReturn(new PageResult<AdminLogItem>(List.of(), 0, 1, 10));

        controller.list("USER", 0L, null, null, null, null, null, 1, 10);

        verify(service).adminPage(AdminLogQuery.of("USER", 0L, null, null, null, null, null), 1, 10);
    }

    @Test
    void unknownActionFilterIsRejectedBeforeHittingTheDatabase() {
        assertThatThrownBy(() -> controller.list("NOT_A_CATEGORY", null, null, null, null, null, null, 1, 10))
                .isInstanceOf(BizException.class);

        verify(service, never()).adminPage(any(), anyInt(), anyInt());
    }

    @Test
    void autoActionIsAValidFilter() {
        when(service.adminPage(any(), anyInt(), anyInt()))
                .thenReturn(new PageResult<AdminLogItem>(List.of(), 0, 1, 10));

        assertThatCode(() -> controller.list("USER_AUTO_UNBAN", null, null, null, null, null, null, 1, 10))
                .doesNotThrowAnyException();
    }

    @Test
    void governanceTargetTypesPassThroughIncludingBoardTagAndAnnouncement() {
        when(service.adminPage(any(), anyInt(), anyInt()))
                .thenReturn(new PageResult<AdminLogItem>(List.of(), 0, 1, 10));

        controller.list(null, null, "announcement", 10L, null, null, null, 1, 10);
        controller.list(null, null, "BOARD", 20L, null, null, null, 1, 10);
        controller.list(null, null, "TAG", 30L, null, null, null, 1, 10);
        // LOG：导出审计自身的目标类型
        controller.list("LOG", null, "LOG", 0L, null, null, null, 1, 10);

        verify(service).adminPage(AdminLogQuery.of(null, null, "ANNOUNCEMENT", 10L, null, null, null), 1, 10);
        verify(service).adminPage(AdminLogQuery.of(null, null, "BOARD", 20L, null, null, null), 1, 10);
        verify(service).adminPage(AdminLogQuery.of(null, null, "TAG", 30L, null, null, null), 1, 10);
    }

    @Test
    void targetIdWithoutTargetTypeIsRejected() {
        assertThatThrownBy(() -> controller.list(null, null, null, 20L, null, null, null, 1, 10))
                .isInstanceOf(BizException.class)
                .hasMessage("按目标 ID 筛选须同时指定 targetType")
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
        verify(service, never()).adminPage(any(), anyInt(), anyInt());
    }

    @Test
    void unknownTargetTypeIsRejected() {
        assertThatThrownBy(() -> controller.list(null, null, "GALLERY", null, null, null, null, 1, 10))
                .isInstanceOf(BizException.class)
                .hasMessage("targetType 筛选值不合法");
    }

    @Test
    void unknownStatusIsRejectedButAllIsAccepted() {
        assertThatThrownBy(() -> controller.list(null, null, null, null, "DONE", null, null, 1, 10))
                .isInstanceOf(BizException.class)
                .hasMessage("status 筛选值不合法");

        when(service.adminPage(any(), anyInt(), anyInt()))
                .thenReturn(new PageResult<AdminLogItem>(List.of(), 0, 1, 10));
        assertThatCode(() -> controller.list(null, null, null, null, "ALL", null, null, 1, 10))
                .doesNotThrowAnyException();
        assertThatCode(() -> controller.list(null, null, null, null, null, null, null, 1, 10))
                .doesNotThrowAnyException();
    }

    @Test
    void fromAfterToIsRejected() {
        assertThatThrownBy(() -> controller.list(null, null, null, null, null, TO, FROM, 1, 10))
                .isInstanceOf(BizException.class)
                .hasMessage("from 不能晚于 to");
        verify(service, never()).adminPage(any(), anyInt(), anyInt());
    }

    private static Parameter operatorIdParameter() throws Exception {
        Method list = AdminLogController.class.getMethod("list", String.class, Long.class,
                String.class, Long.class, String.class, LocalDateTime.class, LocalDateTime.class,
                int.class, int.class);
        for (Parameter parameter : list.getParameters()) {
            if ("operatorId".equals(parameter.getName())) {
                return parameter;
            }
        }
        // 编译未保留参数名时退化为按位置取第 2 个参数
        return list.getParameters()[1];
    }
}
