package com.stellarloft.content.service.impl;

import com.stellarloft.content.service.TaxonomyAdminService;

import com.stellarloft.content.service.BoardService;
import com.stellarloft.content.dto.BoardCreateRequest;
import com.stellarloft.content.dto.TagCreateRequest;
import com.stellarloft.content.dto.TagUpdateRequest;
import com.stellarloft.content.vo.AdminTagResponse;
import com.stellarloft.content.vo.BoardResponse;
import com.stellarloft.content.dto.BoardUpdateRequest;
import com.stellarloft.content.vo.TagAliasItem;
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
 *
 * <p>标签治理轮次（V51）新增的写方法遵守两条约定：
 * <ul>
 *   <li><b>同事务审计</b>：业务写入与 {@code auditRecorder.record} 在同一个 {@code @Transactional} 内，
 *       任一步失败整笔回滚（不会出现「改了标签但日志里没有」）；</li>
 *   <li><b>detail 不含敏感内容</b>：只写标签名 / 别名 / 停用原因，不写用户输入的自由文本正文。</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TaxonomyAdminServiceImpl implements TaxonomyAdminService {

    /** 审计目标类型（t_moderation_log.target_type） */
    private static final String TARGET_TAG = "TAG";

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
        auditRecorder.record(operatorId, ModerationAction.TAG_RENAME, TARGET_TAG, tagId,
                "name: " + before.getName() + " -> " + renamed.name());
        return renamed;
    }

    @Override
    @Transactional
    public TagResponse mergeTags(Long operatorId, Long sourceTagId, Long targetTagId) {
        // 自合并 / 存在性校验在 TagService.merge 内兜底，但问题关系迁移必须先做（tagService.merge 会物理删 source）
        Tag source = tagService.requireById(sourceTagId);
        Tag target = tagService.requireById(targetTagId);
        if (sourceTagId != null && sourceTagId.equals(targetTagId)) {
            // 提前给出确定性错误（避免 qa 侧先做无效迁移）
            throw new BizException(ErrorCode.VALIDATION_FAILED, "不能把标签合并到它自己");
        }
        // 目标必须是启用标签：合并进去的内容会挂到停用标签上，用户无法再为它们选标签。
        // 前置校验放在 qa 迁移之前，避免「迁移完才失败」白耗事务。
        if (!target.active()) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "不能合并到已停用的标签");
        }
        // 1) qa：迁移问题关联行（content 与 qa 同属 content 候选，由 qa 自己动 t_question_tag）
        questionService.mergeTagRelations(sourceTagId, targetTagId);
        // 2) content：迁移帖子关系与别名、源标签名转别名、COUNT 重算两个计数、物理删除 source
        TagResponse merged = tagService.merge(sourceTagId, targetTagId);
        auditRecorder.record(operatorId, ModerationAction.TAG_MERGE, TARGET_TAG, targetTagId,
                "name: " + source.getName() + " -> " + merged.name());
        return merged;
    }

    @Override
    @Transactional
    public void deleteTag(Long operatorId, Long tagId) {
        Tag tag = tagService.requireById(tagId);
        tagService.deleteIfEmpty(tagId);
        auditRecorder.record(operatorId, ModerationAction.TAG_DELETE, TARGET_TAG, tagId, tag.getName());
    }

    // ===== 标签治理轮次新增 =====

    @Override
    @Transactional
    public AdminTagResponse createTag(Long operatorId, TagCreateRequest request) {
        AdminTagResponse created = tagService.create(operatorId, request);
        String detail = "name: " + created.name();
        if (!created.aliases().isEmpty()) {
            detail = detail + ", aliases: " + created.aliases().stream()
                    .map(TagAliasItem::alias).reduce((a, b) -> a + "," + b).orElse("");
        }
        auditRecorder.record(operatorId, ModerationAction.TAG_CREATE, TARGET_TAG, created.id(), detail);
        return created;
    }

    @Override
    @Transactional
    public AdminTagResponse updateTag(Long operatorId, Long tagId, TagUpdateRequest request) {
        Tag before = tagService.requireById(tagId);
        AdminTagResponse updated = tagService.update(tagId, request);
        StringBuilder detail = new StringBuilder("name: ").append(before.getName())
                .append(" -> ").append(updated.name());
        if (Boolean.TRUE.equals(request.keepOldNameAsAlias())) {
            detail.append(", oldNameAsAlias: true");
        }
        auditRecorder.record(operatorId, ModerationAction.TAG_RENAME, TARGET_TAG, tagId, detail.toString());
        return updated;
    }

    @Override
    @Transactional
    public AdminTagResponse activateTag(Long operatorId, Long tagId) {
        AdminTagResponse activated = tagService.setActive(tagId, true);
        auditRecorder.record(operatorId, ModerationAction.TAG_ACTIVATE, TARGET_TAG, tagId, activated.name());
        return activated;
    }

    @Override
    @Transactional
    public AdminTagResponse deactivateTag(Long operatorId, Long tagId, String reason) {
        AdminTagResponse deactivated = tagService.setActive(tagId, false);
        String detail = reason == null || reason.isBlank()
                ? deactivated.name() : deactivated.name() + " / " + reason.trim();
        auditRecorder.record(operatorId, ModerationAction.TAG_DEACTIVATE, TARGET_TAG, tagId, detail);
        return deactivated;
    }

    @Override
    @Transactional
    public TagAliasItem addTagAlias(Long operatorId, Long tagId, String alias) {
        Tag tag = tagService.requireById(tagId);
        TagAliasItem added = tagService.addAlias(operatorId, tagId, alias);
        auditRecorder.record(operatorId, ModerationAction.TAG_ALIAS_ADD, TARGET_TAG, tagId,
                "alias: " + added.alias() + " -> " + tag.getName());
        return added;
    }

    @Override
    @Transactional
    public void removeTagAlias(Long operatorId, Long tagId, Long aliasId) {
        String alias = tagService.removeAlias(tagId, aliasId);
        auditRecorder.record(operatorId, ModerationAction.TAG_ALIAS_REMOVE, TARGET_TAG, tagId,
                "alias: " + alias);
    }
}
