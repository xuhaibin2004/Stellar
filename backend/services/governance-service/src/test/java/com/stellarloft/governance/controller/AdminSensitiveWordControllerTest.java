package com.stellarloft.governance.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.governance.dto.SensitiveWordBatchImportRequest;
import com.stellarloft.governance.dto.SensitiveWordBatchStatusRequest;
import com.stellarloft.governance.dto.SensitiveWordCreateRequest;
import com.stellarloft.governance.dto.SensitiveWordDryRunRequest;
import com.stellarloft.governance.dto.SensitiveWordQuery;
import com.stellarloft.governance.dto.SensitiveWordUpdateRequest;
import com.stellarloft.governance.service.SensitiveWordService;
import com.stellarloft.governance.vo.AdminSensitiveWordItem;
import com.stellarloft.governance.vo.SensitiveWordBatchImportResponse;
import com.stellarloft.governance.vo.SensitiveWordBatchStatusResponse;
import com.stellarloft.governance.vo.SensitiveWordDryRunResponse;
import com.stellarloft.governance.vo.SensitiveWordLexiconStatusResponse;
import com.stellarloft.security.AuthPrincipal;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 后台词库控制器的契约与参数约束（直接 {@code new}，不启容器）。
 *
 * <p>钉死三件事：① 类级鉴权必须是 ADMIN（不是 MODERATOR/ADMIN）；② 参数上限与 DDL / 契约
 * 一致（关键词 64、pageSize 50）；③ 筛选值非法时在 Controller 层就被拦下，Service 一次都不被调用。
 */
class AdminSensitiveWordControllerTest {

    private static final long ADMIN = 9L;
    private static final AuthPrincipal PRINCIPAL = new AuthPrincipal(ADMIN, "ADMIN");

    private final SensitiveWordService service = mock(SensitiveWordService.class);
    private final AdminSensitiveWordController controller = new AdminSensitiveWordController(service);

    private static final AdminSensitiveWordItem ITEM = new AdminSensitiveWordItem(
            1L, "Free", "free", "OTHER", "CONTAINS", true, "MANUAL", null, ADMIN, ADMIN,
            LocalDateTime.of(2026, 12, 1, 10, 0), LocalDateTime.of(2026, 12, 1, 10, 0));

    // ===== 鉴权与参数约束 =====

    @Test
    void classLevelAuthorizationIsAdminOnly() {
        PreAuthorize preAuthorize = AdminSensitiveWordController.class.getAnnotation(PreAuthorize.class);
        assertThat(preAuthorize).isNotNull();
        // 词库决定「什么算违规」，版主不该有写权限
        assertThat(preAuthorize.value()).isEqualTo("hasRole('ADMIN')");
    }

    @Test
    void keywordIsCappedAtTheWordColumnWidth() throws Exception {
        Parameter keyword = parameter("list", "keyword");
        assertThat(keyword.getAnnotation(Size.class)).isNotNull();
        assertThat(keyword.getAnnotation(Size.class).max()).isEqualTo(64);
    }

    @Test
    void pageSizeIsBoundedLikeEveryOtherAdminList() throws Exception {
        Parameter pageSize = parameter("list", "pageSize");
        assertThat(pageSize.getAnnotation(Min.class).value()).isEqualTo(1);
        assertThat(pageSize.getAnnotation(Max.class).value()).isEqualTo(50);
    }

    @Test
    void dryRunTextIsCappedSoASampleCannotBePastedUnbounded() throws Exception {
        assertThat(SensitiveWordDryRunRequest.class.getDeclaredField("text")
                .getAnnotation(Size.class).max()).isEqualTo(5000);
    }

    // ===== 委派与返回契约 =====

    @Test
    void listPassesTheValidatedQueryThrough() {
        when(service.adminPage(any(), anyInt(), anyInt()))
                .thenReturn(new PageResult<AdminSensitiveWordItem>(List.of(ITEM), 1, 1, 10));

        ApiResponse<PageResult<AdminSensitiveWordItem>> response =
                controller.list("free", "SPAM", true, "ALL", 1, 10);

        assertThat(response.code()).isZero();
        assertThat(response.data().total()).isEqualTo(1);
        // ALL 已收敛成 null，关键词已剥通配符：Service 拿到的永远是合法形态
        verify(service).adminPage(SensitiveWordQuery.of("free", "SPAM", true, "ALL"), 1, 10);
    }

    @Test
    void unknownCategoryIsRejectedBeforeTouchingTheService() {
        assertThatThrownBy(() -> controller.list(null, "GALLERY", null, null, 1, 10))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
        verify(service, never()).adminPage(any(), anyInt(), anyInt());
    }

    @Test
    void createReturns201() {
        SensitiveWordCreateRequest request = new SensitiveWordCreateRequest("Free", null, null, true, null);
        when(service.create(anyLong(), any())).thenReturn(ITEM);

        ResponseEntity<ApiResponse<AdminSensitiveWordItem>> response = controller.create(request, PRINCIPAL);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().data()).isSameAs(ITEM);
        verify(service).create(ADMIN, request);
    }

    @Test
    void updatePassesOperatorAndId() {
        SensitiveWordUpdateRequest request = new SensitiveWordUpdateRequest("Free", "SPAM", null, null);
        when(service.update(anyLong(), anyLong(), any())).thenReturn(ITEM);

        assertThat(controller.update(5L, request, PRINCIPAL).data()).isSameAs(ITEM);
        verify(service).update(ADMIN, 5L, request);
    }

    @Test
    void activateAndDeactivateBothDelegate() {
        when(service.activate(anyLong(), anyLong())).thenReturn(ITEM);
        when(service.deactivate(anyLong(), anyLong(), any())).thenReturn(ITEM);

        controller.activate(5L, PRINCIPAL);
        controller.deactivate(5L, null, PRINCIPAL);

        verify(service).activate(ADMIN, 5L);
        verify(service).deactivate(ADMIN, 5L, null);
    }

    @Test
    void deleteReturnsAnEmptySuccessBody() {
        ApiResponse<Void> response = controller.delete(5L, PRINCIPAL);

        assertThat(response.code()).isZero();
        assertThat(response.data()).isNull();
        verify(service).delete(ADMIN, 5L);
    }

    @Test
    void batchEndpointsDelegateTheirRequests() {
        SensitiveWordBatchImportRequest importRequest =
                new SensitiveWordBatchImportRequest(List.of("a", "b"), null, null, true, null);
        SensitiveWordBatchStatusRequest statusRequest =
                new SensitiveWordBatchStatusRequest(List.of(1L), false, null);
        when(service.batchImport(anyLong(), any()))
                .thenReturn(new SensitiveWordBatchImportResponse(2, 2, 0, 3L));
        when(service.batchStatus(anyLong(), any()))
                .thenReturn(new SensitiveWordBatchStatusResponse(1, 1, 4L));

        assertThat(controller.batchImport(importRequest, PRINCIPAL).data().imported()).isEqualTo(2);
        assertThat(controller.batchStatus(statusRequest, PRINCIPAL).data().updated()).isEqualTo(1);

        verify(service).batchImport(ADMIN, importRequest);
        verify(service).batchStatus(ADMIN, statusRequest);
    }

    @Test
    void dryRunDelegatesTheSampleAndReturnsNoWordContent() {
        when(service.dryRun("样本"))
                .thenReturn(new SensitiveWordDryRunResponse(true, 3, 7L, List.of("ABUSE")));

        SensitiveWordDryRunResponse response = controller.dryRun(new SensitiveWordDryRunRequest("样本")).data();

        assertThat(response.hit()).isTrue();
        assertThat(response.matchedCategories()).containsExactly("ABUSE");
        assertThat(response.dynamicVersion()).isEqualTo(7L);
        verify(service).dryRun("样本");
    }

    @Test
    void statusAndReloadDelegate() {
        when(service.status()).thenReturn(new SensitiveWordLexiconStatusResponse(
                5L, 5L, 3, 1, 0, 3, true, LocalDateTime.of(2026, 12, 1, 10, 0)));
        when(service.reload(anyLong())).thenReturn(new SensitiveWordLexiconStatusResponse(
                5L, 5L, 3, 1, 0, 3, true, LocalDateTime.of(2026, 12, 1, 10, 0)));

        assertThat(controller.status().data().dbVersion()).isEqualTo(5L);
        assertThat(controller.reload(PRINCIPAL).data().activeCount()).isEqualTo(3);
        verify(service).reload(ADMIN);
    }

    // ===== 夹具 =====

    private static Parameter parameter(String methodName, String parameterName) throws Exception {
        Method method = null;
        for (Method candidate : AdminSensitiveWordController.class.getDeclaredMethods()) {
            if (candidate.getName().equals(methodName)) {
                method = candidate;
                break;
            }
        }
        assertThat(method).as("找不到方法 %s", methodName).isNotNull();
        for (Parameter parameter : method.getParameters()) {
            if (parameter.getName().equals(parameterName)) {
                return parameter;
            }
        }
        throw new AssertionError("方法 " + methodName + " 没有参数 " + parameterName);
    }
}
