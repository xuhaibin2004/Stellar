package com.stellarloft.content.service;

import com.stellarloft.content.dto.BoardCreateRequest;
import com.stellarloft.content.dto.BoardUpdateRequest;
import com.stellarloft.content.entity.Board;
import com.stellarloft.content.vo.BoardRef;
import com.stellarloft.content.vo.BoardResponse;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 板块服务：content 内所有板块读写的唯一入口。
 *
 * <p>直接使用 MyBatis-Plus {@code BoardMapper}，不再经过 Gateway / CmdExe / QryExe 多层转发。
 * 启停口径保持不变：
 * <ul>
 *   <li>前台列表只含启用板块，按 sort_order 升序；</li>
 *   <li>后台列表含停用板块，按 sort_order、id 升序；</li>
 *   <li>按 slug 查询停用板块按「不存在」处理（404）；</li>
 *   <li>新建 / 改挂板块时要求板块启用；既有内容读取不校验启停。</li>
 * </ul>
 */
public interface BoardService {

    /** 前台板块列表：只含启用板块，按 sort_order 升序 */
    List<BoardResponse> listActive();

    /** 后台板块列表：含停用板块，按 sort_order、id 升序 */
    List<BoardResponse> listAll();

    /** 按 slug 查板块详情；不存在或已停用均抛 404「板块不存在」 */
    BoardResponse getBySlug(String slug);

    /** 新建板块（slug 唯一；并发唯一键冲突翻译为 DUPLICATE_RESOURCE） */
    BoardResponse create(BoardCreateRequest request);

    /** 编辑板块资料（名称 / 简介 / 排序；不接收 slug） */
    BoardResponse update(Long boardId, BoardUpdateRequest request);

    /** 启用 / 停用板块（幂等） */
    BoardResponse setActive(Long boardId, boolean active);

    /** 板块必须存在，不校验启停（既有内容仍可访问口径） */
    Board requireById(Long boardId);

    /** 事务内锁定板块行，用于板块启停与首次公开状态跃迁。 */
    Board requireByIdForUpdate(Long boardId);

    /** 板块必须存在且启用（新建 / 改挂到该板块时使用） */
    Board requireActiveById(Long boardId);

    /** 批量取板块实体，去空去重；返回以 id 为键的 Map，缺失的 id 不会出现在结果里 */
    Map<Long, Board> findByIds(Collection<Long> ids);

    /** 板块必须存在，返回只读快照（不校验启停） */
    BoardRef requireRef(Long boardId);

    /** 板块必须存在且启用，返回只读快照 */
    BoardRef requireActiveRef(Long boardId);

    /** 批量投影为只读快照；缺失的 id 不会出现在结果里 */
    Map<Long, BoardRef> findRefsByIds(Collection<Long> ids);

    /** 原子调整发帖数（delta 可正可负，库侧 GREATEST(...,0) 钳制） */
    void adjustPostCount(Long boardId, int delta);

    /** 原子调整问题数（delta 可正可负，库侧 GREATEST(...,0) 钳制） */
    void adjustQuestionCount(Long boardId, int delta);
}
