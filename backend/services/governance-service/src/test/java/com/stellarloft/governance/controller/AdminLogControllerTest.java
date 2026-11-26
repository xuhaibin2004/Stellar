package com.stellarloft.governance.controller;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.governance.service.ModerationLogService;
import com.stellarloft.governance.vo.AdminLogItem;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 后台日志筛选参数约束。
 *
 * <p>回归点：{@code operatorId} 原本标注 {@code @Positive}（>0），而到期自动解封 / 解禁
 * 写入的操作人是约定的 {@code 0}——那样管理员就永远筛不出系统自动解除的记录。
 */
class AdminLogControllerTest {

    private final ModerationLogService service = mock(ModerationLogService.class);
    private final AdminLogController controller = new AdminLogController(service);

    @Test
    void operatorIdAcceptsZeroSoSystemActionsCanBeFiltered() throws Exception {
        Parameter parameter = operatorIdParameter();
        assertThat(parameter.getAnnotation(Min.class)).isNotNull();
        assertThat(parameter.getAnnotation(Min.class).value()).isZero();
        assertThat(parameter.getAnnotation(Positive.class)).isNull();
    }

    @Test
    void zeroOperatorIdIsPassedThroughToTheQuery() {
        when(service.adminPage(any(), any(), anyInt(), anyInt()))
                .thenReturn(new PageResult<>(List.of(), 0, 1, 10));

        controller.list("USER", 0L, 1, 10);

        verify(service).adminPage("USER", 0L, 1, 10);
    }

    @Test
    void unknownActionFilterIsRejectedBeforeHittingTheDatabase() {
        assertThatThrownBy(() -> controller.list("NOT_A_CATEGORY", null, 1, 10))
                .isInstanceOf(BizException.class);

        verify(service, org.mockito.Mockito.never()).adminPage(any(), any(), anyInt(), anyInt());
    }

    @Test
    void autoActionIsAValidFilter() {
        when(service.adminPage(any(), any(), anyInt(), anyInt()))
                .thenReturn(new PageResult<AdminLogItem>(List.of(), 0, 1, 10));

        assertThatCode(() -> controller.list("USER_AUTO_UNBAN", null, 1, 10))
                .doesNotThrowAnyException();
    }

    private static Parameter operatorIdParameter() throws Exception {
        Method list = AdminLogController.class.getMethod("list", String.class, Long.class, int.class, int.class);
        for (Parameter parameter : list.getParameters()) {
            if ("operatorId".equals(parameter.getName())) {
                return parameter;
            }
        }
        // 编译未保留参数名时退化为按位置取第 2 个参数
        return list.getParameters()[1];
    }
}
