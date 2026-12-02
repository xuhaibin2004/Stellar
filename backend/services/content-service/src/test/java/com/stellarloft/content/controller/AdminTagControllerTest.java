package com.stellarloft.content.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.dto.TagAliasCreateRequest;
import com.stellarloft.content.dto.TagCreateRequest;
import com.stellarloft.content.dto.TagDeactivateRequest;
import com.stellarloft.content.dto.TagMergeRequest;
import com.stellarloft.content.dto.TagUpdateRequest;
import com.stellarloft.content.service.TagService;
import com.stellarloft.content.service.TaxonomyAdminService;
import com.stellarloft.content.vo.AdminTagResponse;
import com.stellarloft.content.vo.TagAliasItem;
import com.stellarloft.content.vo.TagResponse;
import com.stellarloft.security.AuthPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 后台标签接口：参数透传、状态码（201 / 204）与审计入口（Controller 只做组装，编排在 TaxonomyAdminService）。
 */
class AdminTagControllerTest {

    private static final AuthPrincipal ADMIN = new AuthPrincipal(9L, "ADMIN");

    private TagService tagService;
    private TaxonomyAdminService taxonomyAdminService;
    private AdminTagController controller;

    @BeforeEach
    void setUp() {
        tagService = mock(TagService.class);
        taxonomyAdminService = mock(TaxonomyAdminService.class);
        controller = new AdminTagController(tagService, taxonomyAdminService);
    }

    @Test
    void listForwardsKeywordAndActiveFlag() {
        AdminTagResponse item = admin(1L, "java", true);
        when(tagService.adminPage("ja", Boolean.TRUE, 2, 20))
                .thenReturn(new PageResult<>(List.of(item), 1, 2, 20));

        ApiResponse<PageResult<AdminTagResponse>> response =
                controller.list("ja", Boolean.TRUE, 2, 20);

        assertThat(response.data().list()).containsExactly(item);
        verify(tagService).adminPage("ja", Boolean.TRUE, 2, 20);
    }

    @Test
    void createReturns201AndRoutesThroughOrchestrator() {
        AdminTagResponse created = admin(42L, "JavaScript", true);
        when(taxonomyAdminService.createTag(eq(9L), any())).thenReturn(created);

        ResponseEntity<ApiResponse<AdminTagResponse>> response = controller.create(
                new TagCreateRequest("JavaScript", null, List.of("js")), ADMIN);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody().data()).isSameAs(created);
        verify(taxonomyAdminService).createTag(9L, new TagCreateRequest("JavaScript", null, List.of("js")));
    }

    @Test
    void updateForwardsKeepOldNameFlag() {
        when(taxonomyAdminService.updateTag(eq(9L), eq(42L), any())).thenReturn(admin(42L, "JavaScript", true));

        controller.update(42L, new TagUpdateRequest("JavaScript", "前端语言", true), ADMIN);

        verify(taxonomyAdminService).updateTag(9L, 42L, new TagUpdateRequest("JavaScript", "前端语言", true));
    }

    @Test
    void activateAndDeactivateRouteThroughOrchestrator() {
        when(taxonomyAdminService.activateTag(9L, 42L)).thenReturn(admin(42L, "java", true));
        when(taxonomyAdminService.deactivateTag(9L, 42L, "已过时")).thenReturn(admin(42L, "java", false));

        controller.activate(42L, ADMIN);
        controller.deactivate(42L, new TagDeactivateRequest("已过时"), ADMIN);

        verify(taxonomyAdminService).activateTag(9L, 42L);
        verify(taxonomyAdminService).deactivateTag(9L, 42L, "已过时");
    }

    @Test
    void deactivateWithoutBodyIsAllowed() {
        when(taxonomyAdminService.deactivateTag(9L, 42L, null)).thenReturn(admin(42L, "java", false));

        controller.deactivate(42L, null, ADMIN);

        verify(taxonomyAdminService).deactivateTag(9L, 42L, null);
    }

    @Test
    void aliasEndpointsUse201And204() {
        TagAliasItem alias = new TagAliasItem(7L, "js", "MANUAL", null, null);
        when(taxonomyAdminService.addTagAlias(9L, 42L, "js")).thenReturn(alias);

        ResponseEntity<ApiResponse<TagAliasItem>> added =
                controller.addAlias(42L, new TagAliasCreateRequest("js"), ADMIN);
        ResponseEntity<Void> removed = controller.removeAlias(42L, 7L, ADMIN);

        assertThat(added.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(added.getBody().data()).isSameAs(alias);
        assertThat(removed.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(taxonomyAdminService).removeTagAlias(9L, 42L, 7L);
    }

    @Test
    void listAliasesAndDetailAreReadOnly() {
        when(tagService.listAliases(42L)).thenReturn(List.of(new TagAliasItem(7L, "js", "MANUAL", null, null)));
        when(tagService.adminDetail(42L)).thenReturn(admin(42L, "java", true));

        assertThat(controller.listAliases(42L).data()).hasSize(1);
        assertThat(controller.detail(42L).data().id()).isEqualTo(42L);
    }

    @Test
    void mergeAndDeleteKeepExistingContract() {
        when(taxonomyAdminService.mergeTags(9L, 2L, 1L))
                .thenReturn(new TagResponse(1L, "JavaScript", 1, 0, true, null, 0, null));

        ApiResponse<TagResponse> merged = controller.merge(new TagMergeRequest(2L, 1L), ADMIN);
        ResponseEntity<Void> deleted = controller.delete(3L, ADMIN);

        assertThat(merged.data().id()).isEqualTo(1L);
        assertThat(deleted.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(taxonomyAdminService).deleteTag(9L, 3L);
        verify(taxonomyAdminService, org.mockito.Mockito.never()).deleteTag(anyLong(), eq(42L));
    }

    private static AdminTagResponse admin(Long id, String name, boolean active) {
        return new AdminTagResponse(id, name, null, 0, 0, active, List.of(), null, null);
    }
}
