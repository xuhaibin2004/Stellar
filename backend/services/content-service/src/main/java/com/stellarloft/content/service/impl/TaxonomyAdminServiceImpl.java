package com.stellarloft.content.service.impl;

import com.stellarloft.content.service.TaxonomyAdminService;

import com.stellarloft.content.service.BoardService;
import com.stellarloft.content.dto.BoardCreateRequest;
import com.stellarloft.content.vo.BoardResponse;
import com.stellarloft.content.dto.BoardUpdateRequest;
import com.stellarloft.content.vo.TagResponse;
import com.stellarloft.content.entity.Board;
import com.stellarloft.content.entity.Tag;
import com.stellarloft.content.service.TagService;
import com.stellarloft.moderation.api.AuditRecorder;
import com.stellarloft.moderation.api.ModerationAction;
import com.stellarloft.content.service.QuestionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;

/**
 * 板块 / 标签后台编排实现（归属 content.admin，审计经 moderation.api.AuditRecorder 同事务写入）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TaxonomyAdminServiceImpl implements TaxonomyAdminService {

    private final BoardService boardService;
    private final TagService tagService;
    private final QuestionService questionService;
    private final AuditRecorder auditRecorder;

    @Override
    @Transactional
    public BoardResponse createBoard(Long operatorId, BoardCreateRequest request) {
        BoardResponse created = boardService.create(request);
        auditRecorder.record(operatorId, ModerationAction.BOARD_CREATE, "BOARD",
                created.id(), created.slug() + " / " + created.name());
        return created;
    }

    @Override
    @Transactional
    public BoardResponse updateBoard(Long operatorId, Long boardId, BoardUpdateRequest request) {
        Board before = boardService.requireById(boardId);
        BoardResponse updated = boardService.update(boardId, request);
        auditRecorder.record(operatorId, ModerationAction.BOARD_UPDATE, "BOARD", boardId,
                "name: " + before.getName() + " -> " + updated.name());
        return updated;
    }

    @Override
    @Transactional
    public BoardResponse activateBoard(Long operatorId, Long boardId) {
        BoardResponse response = boardService.setActive(boardId, true);
        auditRecorder.record(operatorId, ModerationAction.BOARD_ACTIVATE, "BOARD",
                boardId, response.name());
        return response;
    }

    @Override
    @Transactional
    public BoardResponse deactivateBoard(Long operatorId, Long boardId) {
        BoardResponse response = boardService.setActive(boardId, false);
        auditRecorder.record(operatorId, ModerationAction.BOARD_DEACTIVATE, "BOARD",
                boardId, response.name());
        return response;
    }

    @Override
    @Transactional
    public TagResponse renameTag(Long operatorId, Long tagId, String name) {
        Tag before = tagService.requireById(tagId);
        TagResponse renamed = tagService.rename(tagId, name);
        auditRecorder.record(operatorId, ModerationAction.TAG_RENAME, "TAG", tagId,
                "name: " + before.getName() + " -> " + renamed.name());
        return renamed;
    }

    @Override
    @Transactional
    public TagResponse mergeTags(Long operatorId, Long sourceTagId, Long targetTagId) {
        // 自合并 / 存在性校验在 TagService.merge 内兜底，但问题关系迁移必须先做（tagService.merge 会物理删 source）
        Tag source = tagService.requireById(sourceTagId);
        tagService.requireById(targetTagId);
        if (sourceTagId != null && sourceTagId.equals(targetTagId)) {
            // 提前给出确定性错误（避免 qa 侧先做无效迁移）
            throw new com.stellarloft.common.api.BizException(
                    com.stellarloft.common.api.ErrorCode.VALIDATION_FAILED, "不能把标签合并到它自己");
        }
        // 1) qa：迁移问题关联行（content 与 qa 同属 content 候选，由 qa 自己动 t_question_tag）
        questionService.mergeTagRelations(sourceTagId, targetTagId);
        // 2) content：迁移帖子关系、COUNT 重算两个计数、物理删除 source
        TagResponse merged = tagService.merge(sourceTagId, targetTagId);
        auditRecorder.record(operatorId, ModerationAction.TAG_MERGE, "TAG", targetTagId,
                "name: " + source.getName() + " -> " + merged.name());
        return merged;
    }

    @Override
    @Transactional
    public void deleteTag(Long operatorId, Long tagId) {
        Tag tag = tagService.requireById(tagId);
        tagService.deleteIfEmpty(tagId);
        auditRecorder.record(operatorId, ModerationAction.TAG_DELETE, "TAG", tagId, tag.getName());
    }
}
