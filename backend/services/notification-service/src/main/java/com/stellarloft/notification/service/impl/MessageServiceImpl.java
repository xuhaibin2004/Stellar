package com.stellarloft.notification.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.notification.domain.service.SensitiveContentGuard;
import com.stellarloft.notification.service.ConversationDetail;
import com.stellarloft.notification.vo.ConversationItem;
import com.stellarloft.notification.vo.ConversationReadResponse;
import com.stellarloft.notification.vo.MessageRef;
import com.stellarloft.notification.vo.MessageView;
import com.stellarloft.notification.vo.StartConversationResponse;
import com.stellarloft.notification.converter.ConversationConverter;
import com.stellarloft.notification.converter.MessageConverter;
import com.stellarloft.notification.entity.Conversation;
import com.stellarloft.notification.entity.Message;
import com.stellarloft.notification.event.DirectMessageSentEvent;
import com.stellarloft.notification.map.ConversationMapper;
import com.stellarloft.notification.map.MessageMapper;
import com.stellarloft.notification.support.MessageRateLimiter;
import com.stellarloft.notification.service.MessageService;
import com.stellarloft.notification.domain.service.ConversationPair;
import com.stellarloft.notification.domain.service.MessagePreview;
import com.stellarloft.identity.api.BlockFacade;
import com.stellarloft.identity.api.BlockPair;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.notification.client.UserFacade;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 私信服务实现。
 *
 * <p>发送校验链（顺序即隐私与安全优先级，不能调换）：
 * 参与者 → 本人可用 → 禁言 → 对方可用 → 屏蔽双向 → 内容 → 敏感词 → 频控；
 * 全部通过后才建会话（start）与插消息，校验失败不产生孤儿会话。
 * 未读计数只走原子 SQL；会话更新、频控记录、事件发布在同一事务，
 * SSE 推送由 {@code MessageStreamListener} 在事务提交后完成。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MessageServiceImpl implements MessageService {

    /** 私信内容长度上限（按 code point 计，与 t_message.content VARCHAR(1000) 对齐） */
    public static final int MAX_CONTENT_LENGTH = 1000;

    /** 管理员删除后各方看到的占位文案（会话预览与消息气泡同文案） */
    public static final String DELETED_PLACEHOLDER = "该消息已被删除";

    private final ConversationMapper conversationMapper;
    private final MessageMapper messageMapper;
    private final UserFacade userService;
    private final BlockFacade blockService;
    private final SensitiveContentGuard sensitiveWordChecker;
    private final MessageRateLimiter messageRateLimiter;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate transactionTemplate;

    // ===== 读路径 =====

    @Override
    public PageResult<ConversationItem> listConversations(Long userId, int page, int pageSize) {
        Page<Conversation> result = conversationMapper.selectPage(new Page<>(page, pageSize),
                new LambdaQueryWrapper<Conversation>()
                        .and(w -> w.eq(Conversation::getUserAId, userId).or().eq(Conversation::getUserBId, userId))
                        .orderByDesc(Conversation::getLastMessageAt)
                        .orderByDesc(Conversation::getId));
        // peer 一次批量组装（禁止 N+1）；查不到的（理论不会发生，系统无注销入口）返回「未知用户」，不抛 500
        Map<Long, UserBrief> briefs = userService.findBriefs(
                result.getRecords().stream().map(c -> peerOf(c, userId)).toList());
        List<ConversationItem> items = result.getRecords().stream()
                .map(c -> toItem(c, userId, briefs))
                .toList();
        return new PageResult<>(items, (int) result.getTotal(), (int) result.getCurrent(), (int) result.getSize());
    }

    @Override
    public ConversationDetail getConversation(Long userId, Long conversationId, Long beforeId, int pageSize) {
        Conversation conversation = requireConversationForParticipant(conversationId, userId);
        // 游标分页：多取一条判断 hasMore，返回时去掉；last 的 pageSize 已在控制器层限制 1-50，无注入面
        List<Message> fetched = messageMapper.selectList(new LambdaQueryWrapper<Message>()
                .eq(Message::getConversationId, conversationId)
                .lt(beforeId != null, Message::getId, beforeId)
                .orderByDesc(Message::getId)
                .last("LIMIT " + (pageSize + 1)));
        boolean hasMore = fetched.size() > pageSize;
        List<Message> page = hasMore ? fetched.subList(0, pageSize) : fetched;
        // nextBeforeId 为返回列表最后一条的 id（倒序取尾，即本页最旧的一条）
        Long nextBeforeId = page.isEmpty() ? null : page.get(page.size() - 1).getId();
        List<MessageView> views = page.stream().map(MessageServiceImpl::toView).toList();
        Map<Long, UserBrief> briefs = userService.findBriefs(List.of(peerOf(conversation, userId)));
        return new ConversationDetail(toItem(conversation, userId, briefs), views, hasMore, nextBeforeId);
    }

    @Override
    public int countUnread(Long userId) {
        return conversationMapper.sumUnread(userId);
    }

    // ===== 写路径 =====

    @Override
    public MessageView send(Long userId, Long conversationId, String content) {
        Conversation conversation = requireConversationForParticipant(conversationId, userId);
        Long peerId = peerOf(conversation, userId);
        // 远端校验（requireActiveUser / assertCanCreateContent / assertNotBlocked）放在本地事务之外，避免占用数据库连接等待 Feign
        SendContext ctx = validateSend(userId, peerId, content);
        return transactionTemplate.execute(status -> {
            // 会话行是未读/预览/消息读写的统一串行化点：必须先锁会话，再插入消息。
            requireConversationForParticipantForUpdate(conversationId, userId);
            Message saved = insertMessage(conversationId, userId, peerId, ctx.content());
            conversationMapper.incrementUnread(conversationId, peerId);
            conversationMapper.updateLastMessageIfNewer(conversationId, saved.getId(), saved.getCreatedAt(),
                    MessagePreview.of(saved.getContent()));
            finishSend(ctx.sender(), saved);
            return toView(saved);
        });
    }

    @Override
    public StartConversationResponse start(Long senderId, Long receiverId, String content) {
        // 归一化：自己给自己 → 400「不能给自己发私信」；落库只认 (min, max) 顺序，不用「谁先发起」区分 A/B
        ConversationPair pair = ConversationPair.of(senderId, receiverId);
        // 远端校验（requireActiveUser / assertCanCreateContent / assertNotBlocked）放在本地事务之外
        SendContext ctx = validateSend(senderId, receiverId, content);
        return transactionTemplate.execute(status -> {
            // conversation_id 非空：必须先建（或复用）会话，再插消息；两者同一事务
            Conversation conversation = findOrCreateConversation(pair);
            requireConversationForParticipantForUpdate(conversation.getId(), senderId);
            Message saved = insertMessage(conversation.getId(), senderId, receiverId, ctx.content());
            conversationMapper.incrementUnread(conversation.getId(), receiverId);
            conversationMapper.updateLastMessageIfNewer(conversation.getId(), saved.getId(),
                    saved.getCreatedAt(), MessagePreview.of(saved.getContent()));
            finishSend(ctx.sender(), saved);
            return ConversationConverter.toStartResponse(conversation.getId(), toView(saved));
        });
    }

    @Override
    @Transactional
    public ConversationReadResponse markRead(Long userId, Long conversationId) {
        // 先锁会话行：发送方也必须更新同一行，从而把「清零未读」与「并发 +1」串行化。
        requireConversationForParticipantForUpdate(conversationId, userId);
        // 幂等：没有未读时 readCount=0，仍返回 200
        int readCount = messageMapper.markRead(conversationId, userId);
        conversationMapper.clearUnread(conversationId, userId);
        return ConversationConverter.toReadResponse(readCount, conversationMapper.sumUnread(userId));
    }

    // ===== 举报引用与管理员删除 =====

    @Override
    public MessageRef reportRef(Long messageId, Long reporterId) {
        Message message = requireMessage(messageId);
        boolean participant = message.getSenderId().equals(reporterId) || message.getReceiverId().equals(reporterId);
        // 非参与者与已删除消息一律 20004：不向第三人泄漏消息存在性
        if (!participant || Message.STATUS_DELETED.equals(message.getStatus())) {
            throw new BizException(ErrorCode.NOT_FOUND, "消息不存在");
        }
        return toRef(message);
    }

    @Override
    public MessageRef adminRef(Long messageId) {
        return toRef(requireMessage(messageId));
    }

    @Override
    @Transactional
    public void adminDelete(Long messageId) {
        Message pre = requireMessage(messageId);
        // 与 send / markRead 共用「会话 → 消息」锁序，避免管理员删除与已读清零互相等待。
        conversationMapper.selectByIdForUpdate(pre.getConversationId());
        Message message = messageMapper.selectByIdForUpdate(messageId);
        if (message == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "消息不存在");
        }
        if (Message.STATUS_DELETED.equals(message.getStatus())) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "该消息已被删除");
        }
        messageMapper.update(null, new LambdaUpdateWrapper<Message>()
                .eq(Message::getId, messageId)
                .set(Message::getStatus, Message.STATUS_DELETED));
        // 若删除的是会话最后一条，同步把预览改为占位文案（否则列表泄漏已删内容）；未读数不动（口径按 is_read）
        conversationMapper.fixPreviewIfLast(message.getConversationId(), messageId, DELETED_PLACEHOLDER);
        log.info("管理员删除私信: messageId={}, conversationId={}, senderId={}, receiverId={}",
                messageId, message.getConversationId(), message.getSenderId(), message.getReceiverId());
    }

    // ===== 发送公共链路（send 与 start 共用） =====

    /**
     * 发送上下文：校验通过后的发送者与归一化内容。
     */
    private record SendContext(UserBrief sender, String content) {
    }

    /**
     * 发送前校验链（全部通过才允许动库，失败不产生孤儿会话）。
     */
    private SendContext validateSend(Long senderId, Long receiverId, String content) {
        // 1) 本人必须可用（封禁/禁用 10005）
        UserBrief sender = userService.requireActiveUser(senderId);
        // 2) 禁言期间不能发私信（10006）；但可以读、可以标记已读
        userService.assertCanCreateContent(senderId);
        // 3) 接收者必须可用：不存在 → 404 原样穿透；已封禁/禁用 → 409/20005「对方账号不可用」
        requireAvailableReceiver(receiverId);
        // 4) 屏蔽双向校验（顺序不能反：先「对方拒收」后「你已拉黑」，文案区分但不泄漏第三种信息）
        assertNotBlocked(senderId, receiverId);
        // 5) 内容：trim、非空、≤1000 code point → 6) 敏感词命中即拒绝（与帖子/评论同文案，不回显命中词）
        String trimmed = normalizeContent(content);
        // 7) 频控 20 条/分钟（超限 429/30002）
        messageRateLimiter.tryAcquire(senderId);
        return new SendContext(sender, trimmed);
    }

    /** 插入消息（status=NORMAL、is_read=0）并重读拿 DB 维护的 created_at */
    private Message insertMessage(Long conversationId, Long senderId, Long receiverId, String content) {
        Message message = new Message();
        message.setConversationId(conversationId);
        message.setSenderId(senderId);
        message.setReceiverId(receiverId);
        message.setContent(content);
        message.setIsRead(0);
        message.setStatus(Message.STATUS_NORMAL);
        messageMapper.insert(message);
        Message saved = requireMessage(message.getId());
        log.info("发送私信: messageId={}, senderId={}, receiverId={}", saved.getId(), senderId, receiverId);
        return saved;
    }

    /** 会话更新之后的收尾：频控记录 + 事件发布（同一事务，提交后由 MessageStreamListener 推送） */
    private void finishSend(UserBrief sender, Message saved) {
        // 发送后接收者的全站私信未读数（计数器刚被原子 UPDATE，事务内即为最新）
        int unread = conversationMapper.sumUnread(saved.getReceiverId());
        eventPublisher.publishEvent(new DirectMessageSentEvent(saved.getReceiverId(), saved.getConversationId(),
                saved.getId(), saved.getSenderId(), nicknameOf(sender),
                MessagePreview.of(saved.getContent()), saved.getCreatedAt(), unread));
    }

    // ===== 内部辅助 =====

    private Conversation findOrCreateConversation(ConversationPair pair) {
        LambdaQueryWrapper<Conversation> wrapper = new LambdaQueryWrapper<Conversation>()
                .eq(Conversation::getUserAId, pair.userAId())
                .eq(Conversation::getUserBId, pair.userBId());
        Conversation existing = conversationMapper.selectOne(wrapper);
        if (existing != null) {
            return existing;
        }
        Conversation conversation = new Conversation();
        conversation.setUserAId(pair.userAId());
        conversation.setUserBId(pair.userBId());
        try {
            conversationMapper.insert(conversation);
            return conversation;
        } catch (DuplicateKeyException e) {
            // 并发首条消息：uk_pair 兜底。REPEATABLE READ 下普通 SELECT 会读旧快照，
            // 必须用 FOR UPDATE 锁定读，才能看到赢家已提交的会话。
            Conversation raced = conversationMapper.selectPairForUpdate(pair.userAId(), pair.userBId());
            if (raced != null) {
                return raced;
            }
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "会话创建冲突，请重试");
        }
    }

    private Conversation requireConversationForParticipant(Long conversationId, Long userId) {
        Conversation conversation = Optional.ofNullable(conversationMapper.selectById(conversationId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "会话不存在"));
        return assertParticipant(conversation, userId);
    }

    private Conversation requireConversationForParticipantForUpdate(Long conversationId, Long userId) {
        Conversation conversation = Optional.ofNullable(conversationMapper.selectByIdForUpdate(conversationId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "会话不存在"));
        return assertParticipant(conversation, userId);
    }

    private static Conversation assertParticipant(Conversation conversation, Long userId) {
        boolean participant = conversation.getUserAId().equals(userId) || conversation.getUserBId().equals(userId);
        // 非参与者与不存在一律 404：不返回 403，避免泄漏会话存在性
        if (!participant) {
            throw new BizException(ErrorCode.NOT_FOUND, "会话不存在");
        }
        return conversation;
    }

    private Message requireMessage(Long messageId) {
        return Optional.ofNullable(messageMapper.selectById(messageId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "消息不存在"));
    }

    private void requireAvailableReceiver(Long receiverId) {
        try {
            userService.requireActiveUser(receiverId);
        } catch (BizException e) {
            if (e.getErrorCode() == ErrorCode.ACCOUNT_DISABLED) {
                throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "对方账号不可用");
            }
            throw e;
        }
    }

    /**
     * 屏蔽双向校验：一次批量 RPC 取代两次串行的 {@code isBlocked}。
     *
     * <p><b>为什么必须合并</b>（P0 设计 1.4）：
     * <ul>
     *   <li>{@code isBlocked} 走 {@code GET /internal/users/blocks/check}（读池）。刚提交的拉黑关系
     *       在主从延迟窗口内读不到，会出现「已拉黑但仍能发私信」的漏洞；</li>
     *   <li>{@code findBlockedPairs} 走 {@code POST /internal/users/blocks/batch}（主库），
     *       且实现方 fail-closed；</li>
     *   <li>两个方向合并成一次往返，校验链的网络开销从 2 次降到 1 次。</li>
     * </ul>
     *
     * <p>文案与优先级完全不变：先「对方已拒收你的私信」，再「你已拉黑对方，请先解除」。
     */
    private void assertNotBlocked(Long meId, Long peerId) {
        BlockPair peerBlocksMe = new BlockPair(peerId, meId);
        BlockPair iBlockPeer = new BlockPair(meId, peerId);
        Set<BlockPair> blocked = blockService.findBlockedPairs(List.of(peerBlocksMe, iBlockPeer));
        if (blocked.contains(peerBlocksMe)) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "对方已拒收你的私信");
        }
        if (blocked.contains(iBlockPeer)) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "你已拉黑对方，请先解除");
        }
    }

    private String normalizeContent(String content) {
        if (content == null || content.isBlank()) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "私信内容不能为空");
        }
        String trimmed = content.trim();
        if (trimmed.codePointCount(0, trimmed.length()) > MAX_CONTENT_LENGTH) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "私信最多 " + MAX_CONTENT_LENGTH + " 个字符");
        }
        sensitiveWordChecker.assertClean(trimmed);
        return trimmed;
    }

    private static String nicknameOf(UserBrief sender) {
        return sender.nickname() == null || sender.nickname().isBlank() ? sender.username() : sender.nickname();
    }

    private static Long peerOf(Conversation conversation, Long meId) {
        return conversation.getUserAId().equals(meId) ? conversation.getUserBId() : conversation.getUserAId();
    }

    private static int unreadOf(Conversation conversation, Long meId) {
        Integer unread = conversation.getUserAId().equals(meId) ? conversation.getAUnread() : conversation.getBUnread();
        return unread == null ? 0 : unread;
    }

    private ConversationItem toItem(Conversation conversation, Long meId, Map<Long, UserBrief> briefs) {
        Long peerId = peerOf(conversation, meId);
        UserBrief peer = briefs.getOrDefault(peerId, new UserBrief(peerId, null, "未知用户", null, null));
        return MessageConverter.toConversationItem(conversation, peer, unreadOf(conversation, meId));
    }

    private static MessageView toView(Message message) {
        return MessageConverter.toView(message);
    }

    private static MessageRef toRef(Message message) {
        return MessageConverter.toRef(message);
    }
}
