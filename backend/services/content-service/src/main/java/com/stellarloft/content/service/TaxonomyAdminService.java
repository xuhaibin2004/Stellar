package com.stellarloft.content.service;

import com.stellarloft.content.dto.BoardCreateRequest;
import com.stellarloft.content.vo.BoardResponse;
import com.stellarloft.content.dto.BoardUpdateRequest;
import com.stellarloft.content.vo.TagResponse;

/**
 * 板块 / 标签的后台编排（审核运营轮次新增，仅 ADMIN）。
 *
 * <p>放置位置说明：板块写操作统一委托 {@link BoardService}（签名不带 operator），标签仍为 TagService；
 * 而 BOARD_* / TAG_* 审计要求「同事务」写入。若把审计放进 BoardService 会造成 content → moderation
 * 的反向依赖（违反必须沿用的单向依赖约定）。因此由 moderation 编排：同一事务内调用 BoardService /
 * TagService 并写审计日志（与 AdminContentController 处置内容同思路）。
 * 标签合并先经 qa 的 QuestionService.mergeTagRelations 迁移问题关系，再走 content 的
 * TagService.merge（content 不得依赖 qa）。
 */
public interface TaxonomyAdminService {

    /** 新建板块（审计 BOARD_CREATE，detail 为 slug + name） */
    BoardResponse createBoard(Long operatorId, BoardCreateRequest request);

    /** 编辑板块（审计 BOARD_UPDATE，detail 为 name: 旧 -> 新） */
    BoardResponse updateBoard(Long operatorId, Long boardId, BoardUpdateRequest request);

    /** 启用板块（审计 BOARD_ACTIVATE，幂等） */
    BoardResponse activateBoard(Long operatorId, Long boardId);

    /** 停用板块（审计 BOARD_DEACTIVATE，幂等） */
    BoardResponse deactivateBoard(Long operatorId, Long boardId);

    /** 标签改名（审计 TAG_RENAME，detail 为 name: A -> B） */
    TagResponse renameTag(Long operatorId, Long tagId, String name);

    /**
     * 合并标签（审计 TAG_MERGE，detail 为 name: A -> B）：同一事务内
     * qa 迁移问题关系 → content 迁移帖子关系并重算计数、物理删除 source。
     */
    TagResponse mergeTags(Long operatorId, Long sourceTagId, Long targetTagId);

    /** 删除空标签（审计 TAG_DELETE，detail 为标签名） */
    void deleteTag(Long operatorId, Long tagId);
}
