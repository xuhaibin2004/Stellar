package com.stellarloft.content.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.content.dto.TagCreateRequest;
import com.stellarloft.content.dto.TagUpdateRequest;
import com.stellarloft.content.entity.Tag;
import com.stellarloft.content.service.BoardService;
import com.stellarloft.content.service.QuestionService;
import com.stellarloft.content.service.TagService;
import com.stellarloft.content.vo.AdminTagResponse;
import com.stellarloft.content.vo.TagAliasItem;
import com.stellarloft.content.vo.TagResponse;
import com.stellarloft.moderation.api.AuditRecorder;
import com.stellarloft.moderation.api.ModerationAction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 标签治理后台编排：每个写方法都必须<b>同事务</b>写一条正确的审计动作与 detail（9.3 Phase 2 验收第 1 / 6 条）。
 */
class TaxonomyAdminServiceImplTest {

    private static final Long OPERATOR = 9L;

    private TagService tagService;
    private QuestionService questionService;
    private AuditRecorder auditRecorder;
    private TaxonomyAdminServiceImpl service;

    @BeforeEach
    void setUp() {
        tagService = mock(TagService.class);
        questionService = mock(QuestionService.class);
        auditRecorder = mock(AuditRecorder.class);
        service = new TaxonomyAdminServiceImpl(mock(BoardService.class), tagService, questionService, auditRecorder);
    }

    @Test
    void createTagRecordsTagCreateWithAliasesInDetail() {
        AdminTagResponse created = admin(42L, "JavaScript", List.of("js", "ecmascript"));
        when(tagService.create(eq(OPERATOR), any())).thenReturn(created);

        AdminTagResponse response = service.createTag(OPERATOR,
                new TagCreateRequest("JavaScript", null, List.of("js", "ecmascript")));

        assertThat(response).isSameAs(created);
        verify(auditRecorder).record(OPERATOR, ModerationAction.TAG_CREATE, "TAG", 42L,
                "name: JavaScript, aliases: js,ecmascript");
    }

    @Test
    void updateTagRecordsRenameWithOldAndNewName() {
        when(tagService.requireById(42L)).thenReturn(tag(42L, "JS"));
        when(tagService.update(eq(42L), any())).thenReturn(admin(42L, "JavaScript", List.of()));

        service.updateTag(OPERATOR, 42L, new TagUpdateRequest("JavaScript", null, true));

        verify(auditRecorder).record(OPERATOR, ModerationAction.TAG_RENAME, "TAG", 42L,
                "name: JS -> JavaScript, oldNameAsAlias: true");
    }

    @Test
    void activateAndDeactivateRecordTheirOwnActions() {
        when(tagService.setActive(42L, true)).thenReturn(admin(42L, "JavaScript", List.of()));
        when(tagService.setActive(42L, false)).thenReturn(admin(42L, "JavaScript", List.of()));

        service.activateTag(OPERATOR, 42L);
        service.deactivateTag(OPERATOR, 42L, "  已过时  ");

        verify(auditRecorder).record(OPERATOR, ModerationAction.TAG_ACTIVATE, "TAG", 42L, "JavaScript");
        // 原因只写进审计 detail
        verify(auditRecorder).record(OPERATOR, ModerationAction.TAG_DEACTIVATE, "TAG", 42L,
                "JavaScript / 已过时");
    }

    @Test
    void deactivateWithoutReasonWritesOnlyTheName() {
        when(tagService.setActive(42L, false)).thenReturn(admin(42L, "JavaScript", List.of()));

        service.deactivateTag(OPERATOR, 42L, null);

        verify(auditRecorder).record(OPERATOR, ModerationAction.TAG_DEACTIVATE, "TAG", 42L, "JavaScript");
    }

    @Test
    void aliasAddAndRemoveRecordAliasActions() {
        when(tagService.requireById(42L)).thenReturn(tag(42L, "JavaScript"));
        when(tagService.addAlias(OPERATOR, 42L, "js")).thenReturn(new TagAliasItem(7L, "js", "MANUAL", null, null));
        when(tagService.removeAlias(42L, 7L)).thenReturn("js");

        service.addTagAlias(OPERATOR, 42L, "js");
        service.removeTagAlias(OPERATOR, 42L, 7L);

        verify(auditRecorder).record(OPERATOR, ModerationAction.TAG_ALIAS_ADD, "TAG", 42L, "alias: js -> JavaScript");
        verify(auditRecorder).record(OPERATOR, ModerationAction.TAG_ALIAS_REMOVE, "TAG", 42L, "alias: js");
    }

    @Test
    void deleteTagStillRecordsTagDelete() {
        when(tagService.requireById(42L)).thenReturn(tag(42L, "JavaScript"));

        service.deleteTag(OPERATOR, 42L);

        verify(tagService).deleteIfEmpty(42L);
        verify(auditRecorder).record(OPERATOR, ModerationAction.TAG_DELETE, "TAG", 42L, "JavaScript");
    }

    // ===== 合并：目标停用前置拒绝，不白耗 qa 迁移事务 =====

    @Test
    void mergeIntoDeactivatedTargetIsRejectedBeforeMigratingQuestionRelations() {
        when(tagService.requireById(2L)).thenReturn(tag(2L, "source"));
        Tag disabledTarget = tag(1L, "target");
        disabledTarget.setIsActive(0);
        when(tagService.requireById(1L)).thenReturn(disabledTarget);

        assertThatThrownBy(() -> service.mergeTags(OPERATOR, 2L, 1L))
                .isInstanceOf(BizException.class)
                .hasMessage("不能合并到已停用的标签")
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));

        verify(questionService, never()).mergeTagRelations(anyLong(), anyLong());
        verify(tagService, never()).merge(anyLong(), anyLong());
        verifyNoInteractions(auditRecorder);
    }

    @Test
    void mergeMigratesQuestionsThenContentAndRecordsTagMerge() {
        when(tagService.requireById(2L)).thenReturn(tag(2L, "JS"));
        when(tagService.requireById(1L)).thenReturn(tag(1L, "JavaScript"));
        when(tagService.merge(2L, 1L)).thenReturn(new TagResponse(1L, "JavaScript", 1, 0, true, null, 0, null));

        service.mergeTags(OPERATOR, 2L, 1L);

        var order = org.mockito.Mockito.inOrder(questionService, tagService);
        order.verify(questionService).mergeTagRelations(2L, 1L);
        order.verify(tagService).merge(2L, 1L);
        verify(auditRecorder).record(OPERATOR, ModerationAction.TAG_MERGE, "TAG", 1L,
                "name: JS -> JavaScript");
    }

    @Test
    void selfMergeIsRejectedEarly() {
        when(tagService.requireById(2L)).thenReturn(tag(2L, "JS"));

        assertThatThrownBy(() -> service.mergeTags(OPERATOR, 2L, 2L))
                .isInstanceOf(BizException.class)
                .hasMessage("不能把标签合并到它自己");
        verify(questionService, never()).mergeTagRelations(anyLong(), anyLong());
        verify(auditRecorder, never()).record(anyLong(), anyString(), anyString(), anyLong(), anyString());
    }

    private static Tag tag(Long id, String name) {
        Tag tag = new Tag();
        tag.setId(id);
        tag.setName(name);
        tag.setIsActive(1);
        return tag;
    }

    private static AdminTagResponse admin(Long id, String name, List<String> aliases) {
        List<TagAliasItem> items = aliases.stream()
                .map(alias -> new TagAliasItem((long) alias.hashCode(), alias, "MANUAL", null, null))
                .toList();
        return new AdminTagResponse(id, name, null, 0, 0, true, items, null, null);
    }
}
