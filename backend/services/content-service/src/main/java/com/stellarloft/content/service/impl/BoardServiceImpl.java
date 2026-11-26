package com.stellarloft.content.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.cache.JsonCache;
import com.stellarloft.content.converter.BoardConverter;
import com.stellarloft.content.domain.service.BoardPolicy;
import com.stellarloft.content.dto.BoardCreateRequest;
import com.stellarloft.content.dto.BoardUpdateRequest;
import com.stellarloft.content.entity.Board;
import com.stellarloft.content.map.BoardMapper;
import com.stellarloft.content.service.BoardService;
import com.stellarloft.content.vo.BoardRef;
import com.stellarloft.content.vo.BoardResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 板块服务实现（MyBatis-Plus）。
 *
 * <p>原 {@code BoardGatewayImpl}、3 个 CommandExe、4 个 QryExe 与 {@code BoardAssembler}
 * 的行为合并到这里：排序、启停过滤、404 口径、唯一键翻译和原子计数均按原实现保留。
 */
@Service
@RequiredArgsConstructor
public class BoardServiceImpl implements BoardService {

    private static final String CACHE_KEY_ACTIVE = "board:active";
    private static final Duration CACHE_TTL = Duration.ofMinutes(10);

    private final BoardMapper boardMapper;
    private final JsonCache cache;

    @Override
    public List<BoardResponse> listActive() {
        // 导航 / 发帖下拉每次进页面都要读，但板块改动极少 → 缓存 10 分钟，写操作后主动失效
        return cache.get(CACHE_KEY_ACTIVE, new TypeReference<List<BoardResponse>>() {
                })
                .orElseGet(() -> {
                    List<BoardResponse> boards = loadActive();
                    cache.put(CACHE_KEY_ACTIVE, boards, CACHE_TTL);
                    return boards;
                });
    }

    private List<BoardResponse> loadActive() {
        // 停用板块前台不可见：导航 / 发帖下拉只回启用板块（后台 listAll 不过滤）
        return boardMapper.selectList(new LambdaQueryWrapper<Board>()
                        .eq(Board::getIsActive, 1)
                        .orderByAsc(Board::getSortOrder))
                .stream()
                .map(BoardConverter::toResponse)
                .toList();
    }

    @Override
    public List<BoardResponse> listAll() {
        return boardMapper.selectList(new LambdaQueryWrapper<Board>()
                        .orderByAsc(Board::getSortOrder)
                        .orderByAsc(Board::getId))
                .stream()
                .map(BoardConverter::toResponse)
                .toList();
    }

    @Override
    public BoardResponse getBySlug(String slug) {
        Board board = findBySlug(slug)
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "板块不存在"));
        if (!board.active()) {
            throw new BizException(ErrorCode.NOT_FOUND, "板块不存在");
        }
        return BoardConverter.toResponse(board);
    }

    @Override
    @Transactional
    public BoardResponse create(BoardCreateRequest request) {
        String slug = BoardPolicy.normalizeSlug(request.slug());
        if (findBySlug(slug).isPresent()) {
            throw new BizException(ErrorCode.DUPLICATE_RESOURCE, "板块标识已存在");
        }
        Board board = Board.create(slug, BoardPolicy.requireName(request.name()),
                request.description(), BoardPolicy.normalizeSortOrder(request.sortOrder()));
        try {
            boardMapper.insert(board);
        } catch (DuplicateKeyException e) {
            // 并发下唯一键兜底（预检查已覆盖常规路径）
            throw new BizException(ErrorCode.DUPLICATE_RESOURCE, "板块标识已存在");
        }
        cache.evict(CACHE_KEY_ACTIVE);
        return BoardConverter.toResponse(board);
    }

    @Override
    @Transactional
    public BoardResponse update(Long boardId, BoardUpdateRequest request) {
        Board board = requireById(boardId);
        board.updateProfile(BoardPolicy.requireName(request.name()),
                request.description(), BoardPolicy.normalizeSortOrder(request.sortOrder()));
        boardMapper.updateById(board);
        cache.evict(CACHE_KEY_ACTIVE);
        return BoardConverter.toResponse(board);
    }

    @Override
    @Transactional
    public BoardResponse setActive(Long boardId, boolean active) {
        Board board = requireByIdForUpdate(boardId);
        board.activate(active);
        boardMapper.updateById(board);
        cache.evict(CACHE_KEY_ACTIVE);
        return BoardConverter.toResponse(board);
    }

    @Override
    public Board requireById(Long boardId) {
        return Optional.ofNullable(boardMapper.selectById(boardId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "板块不存在"));
    }

    @Override
    public Board requireByIdForUpdate(Long boardId) {
        return Optional.ofNullable(boardMapper.selectByIdForUpdate(boardId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "板块不存在"));
    }

    @Override
    public Board requireActiveById(Long boardId) {
        Board board = requireById(boardId);
        board.requireActive();
        return board;
    }

    @Override
    public Map<Long, Board> findByIds(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        List<Long> distinctIds = ids.stream().filter(Objects::nonNull).distinct().toList();
        if (distinctIds.isEmpty()) {
            return Map.of();
        }
        return boardMapper.selectBatchIds(distinctIds).stream()
                .collect(Collectors.toMap(Board::getId, Function.identity()));
    }

    @Override
    public BoardRef requireRef(Long boardId) {
        return BoardConverter.toRef(requireById(boardId));
    }

    @Override
    public BoardRef requireActiveRef(Long boardId) {
        return BoardConverter.toRef(requireActiveById(boardId));
    }

    @Override
    public Map<Long, BoardRef> findRefsByIds(Collection<Long> ids) {
        return findByIds(ids).entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, entry -> BoardConverter.toRef(entry.getValue())));
    }

    @Override
    public void adjustPostCount(Long boardId, int delta) {
        boardMapper.adjustPostCount(boardId, delta);
    }

    @Override
    public void adjustQuestionCount(Long boardId, int delta) {
        boardMapper.adjustQuestionCount(boardId, delta);
    }

    private Optional<Board> findBySlug(String slug) {
        return Optional.ofNullable(boardMapper.selectOne(
                new LambdaQueryWrapper<Board>().eq(Board::getSlug, slug)));
    }
}
