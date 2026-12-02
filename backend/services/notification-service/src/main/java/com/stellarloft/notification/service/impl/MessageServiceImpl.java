package com.stellarloft.notification.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.common.metrics.BlockMetrics;
import com.stellarloft.notification.domain.service.SensitiveContentGuard;
import com.stellarloft.notification.service.ConversationDetail;
import com.stellarloft.notification.vo.ConversationHideResponse;
import com.stellarloft.notification.vo.ConversationItem;
import com.stellarloft.notification.vo.ConversationReadResponse;
import com.stellarloft.notification.vo.MessageDeleteResponse;
import com.stellarloft.notification.vo.MessageRef;
import com.stellarloft.notification.vo.MessageView;
import com.stellarloft.notification.vo.StartConversationResponse;
import com.stellarloft.notification.converter.ConversationConverter;
import com.stellarloft.notification.converter.MessageConverter;
import com.stellarloft.notification.entity.Conversation;
import com.stellarloft.notification.entity.Message;
import com.stellarloft.notification.event.DirectMessageRecalledEvent;
import com.stellarloft.notification.event.DirectMessageSentEvent;
import com.stellarloft.notification.event.DirectMessageUnreadSyncEvent;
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
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
 *
 * <p>历史私信口径：拉黑只拦截新的私信发送与建会话，双方既有的历史会话与历史消息
 * 仍保留只读查看、标已读与举报举证能力，不因拉黑而删除或隐藏；
 * 撤回 / 单向删除 / 隐藏会话均不受拉黑状态拦截（允许受害者整理自己的收件箱）。
 *
 * <p>会话内写路径的锁序铁律：先 {@code selectByIdForUpdate(t_conversation)} 再
 * {@code selectByIdForUpdate(t_message)}，与 send / markRead / adminDelete /
 * 注销清理保持一致，防止死锁。
 */
@Slf4j
@Service
public class MessageServiceImpl implements MessageService {

    /** 私信内容长度上限（按 code point 计，与 t_message.content VARCHAR(1000) 对齐） */
    public static final int MAX_CONTENT_LENGTH = 1000;

    /** 管理员删除后各方看到的占位文案（会话预览与消息气泡同文案） */
    public static final String DELETED_PLACEHOLDER = "该消息已被删除";

    /** 发送者撤回后双方看到的共享预览占位文案（前端可结合 last_message_sender_id 渲染「你撤回了一条消息」） */
    public static final String RECALLED_PLACEHOLDER = "该消息已撤回";

    private final ConversationMapper conversationMapper;
    private final MessageMapper messageMapper;
    private final UserFacade userService;
    private final BlockFacade blockService;
    private final SensitiveContentGuard sensitiveWordChecker;
    private final MessageRateLimiter messageRateLimiter;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate transactionTemplate;
    /** 时间源：生产 Asia/Shanghai（与 JacksonConfig 全局序列化口径一致），测试注入固定时钟 */
    private final Clock clock;

    /** 撤回时间窗（秒）：发送者仅可在发送后该窗口内撤回；字段初始值即默认窗口，单测免 Spring 也是 120 */
    @Value("${stellar.message.recall-window-seconds:120}")
    private int recallWindowSeconds = 120;

    @Autowired
    public MessageServiceImpl(ConversationMapper conversationMapper,
                              MessageMapper messageMapper,
                              UserFacade userService,
                              BlockFacade blockService,
                              SensitiveContentGuard sensitiveWordChecker,
                              MessageRateLimiter messageRateLimiter,
                              ApplicationEventPublisher eventPublisher,
                              TransactionTemplate transactionTemplate) {
        this(conversationMapper, messageMapper, userService, blockService, sensitiveWordChecker,
                messageRateLimiter, eventPublisher, transactionTemplate,
                Clock.system(ZoneId.of("Asia/Shanghai")));
    }

    /**
     * 测试缝：注入固定时钟控制撤回时间窗。未标 {@code @Autowired}——Spring 只认上面的 8 参构造器；
     * 本服务既有测试位于 {@code .service} 包（非 impl 同包），故不能收窄为包私有。
     */
    public MessageServiceImpl(ConversationMapper conversationMapper,
                              MessageMapper messageMapper,
                              UserFacade userService,
                              BlockFacade blockService,
                              SensitiveContentGuard sensitiveWordChecker,
                              MessageRateLimiter messageRateLimiter,
                              ApplicationEventPublisher eventPublisher,
                              TransactionTemplate transactionTemplate,
                              Clock clock) {
        this.conversationMapper = conversationMapper;
        this.messageMapper = messageMapper;
        this.userService = userService;
        this.blockService = blockService;
        this.sensitiveWordChecker = sensitiveWordChecker;
        this.messageRateLimiter = messageRateLimiter;
        this.eventPublisher = eventPublisher;
        this.transactionTemplate = transactionTemplate;
        this.clock = clock;
    }

    // ===== 读路径 =====

    @Override
    public PageResult<ConversationItem> listConversations(Long userId, int page, int pageSize) {
        int total = conversationMapper.countVisibleConversations(userId);
        int offset = (page - 1) * pageSize;
        List<Conversation> rows = total > 0 && offset < total
                ? conversationMapper.listVisibleConversations(userId, offset, pageSize)
                : List.of();
        // peer 一次批量组装（禁止 N+1）；查不到的（理论不会发生，系统无注销入口）返回「未知用户」，不抛 500
        Map<Long, UserBrief> briefs = rows.isEmpty() ? Map.of()
                : userService.findBriefs(rows.stream().map(c -> peerOf(c, userId)).toList());
        List<ConversationItem> items = rows.stream()
                .map(c -> toItem(c, userId, briefs))
                .toList();
        return new PageResult<>(items, total, page, pageSize);
    }

    @Override
    public ConversationDetail getConversation(Long userId, Long conversationId, Long beforeId, int pageSize) {
        Conversation conversation = requireConversationForParticipant(conversationId, userId);
        Long clearedBeforeId = myClearedBeforeIdOf(conversation, userId);
        // 游标分页：多取一条判断 hasMore，返回时去掉；last 的 pageSize 已在控制器层限制 1-50，无注入面。
        // 过滤：本人单向删（只隐藏自己一侧）+ 清屏水位以下的老历史（clearHistory 后永久不可见）。
        // 注意两侧删除过滤必须用 or(Consumer)：无参 or() 不会改写 and(Consumer) 段自带的 AND 连接符
        List<Message> fetched = messageMapper.selectList(new LambdaQueryWrapper<Message>()
                .eq(Message::getConversationId, conversationId)
                .and(w -> w
                        .and(x -> x.eq(Message::getSenderId, userId).eq(Message::getDeletedBySender, 0))
                        .or(x -> x.eq(Message::getReceiverId, userId).eq(Message::getDeletedByReceiver, 0)))
                .gt(clearedBeforeId != null, Message::getId, clearedBeforeId)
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

    // ===== 写路径：发送与已读 =====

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
                    MessagePreview.of(saved.getContent()), saved.getSenderId(), saved.getStatus());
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
                    saved.getCreatedAt(), MessagePreview.of(saved.getContent()),
                    saved.getSenderId(), saved.getStatus());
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

    // ===== 写路径：撤回 / 单向删除 / 隐藏会话 =====

    @Override
    public MessageView recall(Long userId, Long messageId) {
        // 封禁/禁用账号禁止写操作；远端调用留在事务外（与 send 同口径）。禁言与拉黑不拦截撤回。
        userService.requireActiveUser(userId);
        Message pre = requireMessage(messageId);
        assertParticipantAndNotDeletedForMe(pre, userId);
        if (!pre.getSenderId().equals(userId)) {
            // 接收方（或非发送方场景）不能撤回他人消息；本人已单向删的上面已 404
            throw new BizException(ErrorCode.FORBIDDEN, "只能撤回自己发送的消息");
        }
        return transactionTemplate.execute(status -> MessageConverter.toView(doRecall(pre)));
    }

    private Message doRecall(Message pre) {
        // 严格锁序：先锁会话行，再锁消息行（与 send / markRead / adminDelete 一致，防死锁）
        Conversation conversation = requireConversationForParticipantForUpdate(pre.getConversationId(), pre.getSenderId());
        Message message = messageMapper.selectByIdForUpdate(pre.getId());
        if (message == null || isDeletedForUser(message, pre.getSenderId())) {
            throw new BizException(ErrorCode.NOT_FOUND, "消息不存在");
        }
        if (Message.STATUS_DELETED.equals(message.getStatus())) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "该消息已被删除");
        }
        if (Message.STATUS_RECALLED.equals(message.getStatus())) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "该消息已被撤回");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (message.getCreatedAt().plusSeconds(recallWindowSeconds).isBefore(now)) {
            // 恰好等于窗口边界（plusSeconds == now）仍允许撤回
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "发送超过 2 分钟的消息无法撤回");
        }
        boolean wasUnread = Integer.valueOf(0).equals(message.getIsRead());
        messageMapper.markRecalled(message.getId(), now);
        if (wasUnread) {
            // 未读不变量：消息置已读的同时原子扣减接收者计数（GREATEST 钳制防负数）
            conversationMapper.decrementUnread(conversation.getId(), message.getReceiverId(), 1);
        }
        // 共享预览：撤回的是会话最后一条时改占位文案 + last_message_status；非末条不动
        conversationMapper.fixPreviewStatusIfLast(conversation.getId(), message.getId(),
                RECALLED_PLACEHOLDER, Message.STATUS_RECALLED);
        // 按侧覆写预览若恰好落在本消息上（对方此前单向删了更新一条），同样改为占位防泄漏
        conversationMapper.fixOverridePreviewIfLast(conversation.getId(), message.getId(), RECALLED_PLACEHOLDER);
        boolean wasLastMessage = Objects.equals(conversation.getLastMessageId(), message.getId());
        int receiverUnread = conversationMapper.sumUnread(message.getReceiverId());
        int senderUnread = conversationMapper.sumUnread(message.getSenderId());
        eventPublisher.publishEvent(new DirectMessageRecalledEvent(message.getReceiverId(), message.getSenderId(),
                message.getConversationId(), message.getId(), now, receiverUnread, senderUnread,
                wasLastMessage, wasLastMessage ? RECALLED_PLACEHOLDER : null));
        log.info("用户撤回私信: messageId={}, conversationId={}, senderId={}, receiverId={}",
                message.getId(), message.getConversationId(), message.getSenderId(), message.getReceiverId());
        // 复读返回 RECALLED 状态的最新行（toView 会置空 content）
        return requireMessage(message.getId());
    }

    @Override
    public MessageDeleteResponse deleteForUser(Long userId, Long messageId) {
        userService.requireActiveUser(userId);
        Message pre = requireMessage(messageId);
        assertParticipantAndNotDeletedForMe(pre, userId);
        return transactionTemplate.execute(status -> doDeleteForUser(pre, userId));
    }

    private MessageDeleteResponse doDeleteForUser(Message pre, Long userId) {
        Conversation conversation = requireConversationForParticipantForUpdate(pre.getConversationId(), userId);
        Message message = messageMapper.selectByIdForUpdate(pre.getId());
        if (message == null || isDeletedForUser(message, userId)) {
            // 并发窗口内被本人重复删除：幂等语义收敛为 404（对本人而言已不存在）
            throw new BizException(ErrorCode.NOT_FOUND, "消息不存在");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        boolean iAmSender = message.getSenderId().equals(userId);
        // 单向删除：只置本侧标记，绝不改 status/content；对方视图与取证零影响
        if (iAmSender) {
            messageMapper.markDeletedBySender(message.getId());
        } else {
            messageMapper.markDeletedByReceiver(message.getId());
        }
        // 未读守恒：本人未读该消息时同步标已读并扣减己方计数（对方未读不受影响）
        boolean wasMyUnread = !iAmSender && Integer.valueOf(0).equals(message.getIsRead());
        if (wasMyUnread) {
            messageMapper.markMessageRead(message.getId(), now);
            conversationMapper.decrementUnread(conversation.getId(), userId, 1);
        }
        // 己方局部预览刷新：仅当被删的恰是我方视图当前末条时，回退到上一条仍可见的消息
        Long myOverrideId = myOverrideIdOf(conversation, userId);
        Long myEffectiveLastId = myOverrideId != null ? myOverrideId : conversation.getLastMessageId();
        if (Objects.equals(myEffectiveLastId, message.getId())) {
            refreshMyOverridePreview(conversation, userId);
        }
        int conversationUnread = Math.max(unreadOf(conversation, userId) - (wasMyUnread ? 1 : 0), 0);
        int totalUnread = conversationMapper.sumUnread(userId);
        // 仅推送给操作者本人的角标同步帧（严禁推送给对方）
        eventPublisher.publishEvent(new DirectMessageUnreadSyncEvent(userId, conversation.getId(), totalUnread));
        log.info("用户单向删除私信: messageId={}, conversationId={}, userId={}, side={}",
                message.getId(), conversation.getId(), userId, iAmSender ? "sender" : "receiver");
        return new MessageDeleteResponse(true, conversationUnread, totalUnread);
    }

    @Override
    public ConversationHideResponse hideConversation(Long userId, Long conversationId, boolean clearHistory) {
        userService.requireActiveUser(userId);
        return transactionTemplate.execute(status -> doHideConversation(userId, conversationId, clearHistory));
    }

    private ConversationHideResponse doHideConversation(Long userId, Long conversationId, boolean clearHistory) {
        Conversation conversation = requireConversationForParticipantForUpdate(conversationId, userId);
        // 隐藏单向生效：只置本侧 hidden，对方列表不受影响
        conversationMapper.markHidden(conversationId, userId);
        // 无论是否清屏都清零未读：先标已读（满足 V8 a_unread/b_unread == COUNT(is_read=0) 不变量）再清零计数
        messageMapper.markRead(conversationId, userId);
        conversationMapper.clearUnread(conversationId, userId);
        if (clearHistory) {
            // 清屏水位只进不退：GREATEST(既有水位, 当前末条) 在锁行上取值；新消息不会回退水位
            Long lastMessageId = conversation.getLastMessageId() == null ? 0L : conversation.getLastMessageId();
            Long existingWatermark = myClearedBeforeIdOf(conversation, userId);
            Long watermark = Math.max(existingWatermark == null ? 0L : existingWatermark, lastMessageId);
            conversationMapper.advanceClearedWatermark(conversationId, userId, watermark);
            // 清屏后我方列表末条覆写为「无可见消息」占位（时间快照取共享末条时间，供前端排序语境）
            conversationMapper.updateMyOverrideLastMessage(conversationId, userId, 0L,
                    conversation.getLastMessageAt() == null ? conversation.getCreatedAt() : conversation.getLastMessageAt(),
                    "");
        }
        int totalUnread = conversationMapper.sumUnread(userId);
        eventPublisher.publishEvent(new DirectMessageUnreadSyncEvent(userId, conversationId, totalUnread));
        log.info("用户隐藏会话: conversationId={}, userId={}, clearHistory={}", conversationId, userId, clearHistory);
        return new ConversationHideResponse(true, clearHistory, totalUnread);
    }

    // ===== 举报引用与管理员删除 =====

    @Override
    public MessageRef reportRef(Long messageId, Long reporterId) {
        Message message = requireMessage(messageId);
        boolean participant = message.getSenderId().equals(reporterId) || message.getReceiverId().equals(reporterId);
        // 非参与者、非 NORMAL 状态（管理员已删/发送者已撤回）与本人已单向删的消息一律 20004：
        // 不向第三人泄漏消息存在性；撤回前的举报工单已入库，管理员仍可通过 adminRef 查证原文
        if (!participant || !Message.STATUS_NORMAL.equals(message.getStatus())
                || isDeletedForUser(message, reporterId)) {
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
        // RECALLED 消息允许管理员升级处置为 DELETED（违规消息仍可被追责，原文保留供审计）
        messageMapper.update(null, new LambdaUpdateWrapper<Message>()
                .eq(Message::getId, messageId)
                .set(Message::getStatus, Message.STATUS_DELETED));
        // 若删除的是会话最后一条，同步把共享预览改为占位文案并记录状态（否则列表泄漏已删内容）；未读数不动（口径按 is_read）
        conversationMapper.fixPreviewStatusIfLast(message.getConversationId(), messageId,
                DELETED_PLACEHOLDER, Message.STATUS_DELETED);
        // 按侧覆写预览若恰好落在本消息上，同样改为占位，防止覆写列残留已删原文
        conversationMapper.fixOverridePreviewIfLast(message.getConversationId(), messageId, DELETED_PLACEHOLDER);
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

    /**
     * 撤回 / 单向删除共用的预检：非参与者或本人已单向删一律 404「消息不存在」，
     * 不返回 403、不提示「已删除」，防止泄漏消息存在性与本人操作痕迹。
     */
    private static void assertParticipantAndNotDeletedForMe(Message message, Long userId) {
        boolean iAmSender = message.getSenderId().equals(userId);
        boolean iAmReceiver = message.getReceiverId().equals(userId);
        if (!iAmSender && !iAmReceiver) {
            throw new BizException(ErrorCode.NOT_FOUND, "消息不存在");
        }
        if (isDeletedForUser(message, userId)) {
            // 己方已删过：对本人而言已不存在（与列表/详情/导出口径一致）
            throw new BizException(ErrorCode.NOT_FOUND, "消息不存在");
        }
    }

    /** 该消息对 userId 是否已单向删除（仅参与者语境调用；非参与者恒 false，由参与者检查兜底） */
    private static boolean isDeletedForUser(Message message, Long userId) {
        if (message.getSenderId().equals(userId)) {
            return Integer.valueOf(1).equals(message.getDeletedBySender());
        }
        if (message.getReceiverId().equals(userId)) {
            return Integer.valueOf(1).equals(message.getDeletedByReceiver());
        }
        return false;
    }

    private static Long myOverrideIdOf(Conversation conversation, Long meId) {
        return conversation.getUserAId().equals(meId)
                ? conversation.getAOverrideLastMessageId()
                : conversation.getBOverrideLastMessageId();
    }

    private static Long myClearedBeforeIdOf(Conversation conversation, Long meId) {
        return conversation.getUserAId().equals(meId)
                ? conversation.getAClearedBeforeId()
                : conversation.getBClearedBeforeId();
    }

    /**
     * 刷新我方局部覆写末条：查我方仍可见的最新 1 条（排除本侧单向删 + 清屏水位以下），
     * 把它的 (id, createdAt, 按状态脱敏预览) 写入我方覆写列；一条都查不到时覆写为
     * 0/last_message_at/空串（列表展示「暂无可见消息」）。只写我方一侧字段，对方零改动。
     */
    private void refreshMyOverridePreview(Conversation conversation, Long userId) {
        Long clearedBeforeId = myClearedBeforeIdOf(conversation, userId);
        // 与 getConversation 同口径：or(Consumer) 连接双侧删除过滤（无参 or() 会被 and(Consumer) 的
        // 自带 AND 覆盖，导致两条分支被 AND 起来而永远查不到可见消息）
        List<Message> visible = messageMapper.selectList(new LambdaQueryWrapper<Message>()
                .eq(Message::getConversationId, conversation.getId())
                .and(w -> w
                        .and(x -> x.eq(Message::getSenderId, userId).eq(Message::getDeletedBySender, 0))
                        .or(x -> x.eq(Message::getReceiverId, userId).eq(Message::getDeletedByReceiver, 0)))
                .gt(clearedBeforeId != null, Message::getId, clearedBeforeId)
                .orderByDesc(Message::getId)
                .last("LIMIT 1"));
        if (visible.isEmpty()) {
            conversationMapper.updateMyOverrideLastMessage(conversation.getId(), userId, 0L,
                    conversation.getLastMessageAt() == null ? LocalDateTime.now(clock) : conversation.getLastMessageAt(),
                    "");
            return;
        }
        Message last = visible.get(0);
        conversationMapper.updateMyOverrideLastMessage(conversation.getId(), userId, last.getId(),
                last.getCreatedAt(), previewByStatus(last));
    }

    /** 按消息状态给出预览文案：NORMAL 用原文摘要；RECALLED / DELETED 用占位（覆写列也绝不残留原文） */
    private static String previewByStatus(Message message) {
        if (Message.STATUS_RECALLED.equals(message.getStatus())) {
            return RECALLED_PLACEHOLDER;
        }
        if (Message.STATUS_DELETED.equals(message.getStatus())) {
            return DELETED_PLACEHOLDER;
        }
        return MessagePreview.of(message.getContent());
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
        boolean targetBlocked = blocked.contains(peerBlocksMe);
        boolean actorBlocked = blocked.contains(iBlockPeer);
        if (targetBlocked || actorBlocked) {
            BlockMetrics.recordIntercepted("notification", "direct_message", targetBlocked, actorBlocked);
        }
        if (targetBlocked) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "对方已拒收你的私信");
        }
        if (actorBlocked) {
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
        return MessageConverter.toConversationItem(conversation, peer, unreadOf(conversation, meId), meId);
    }

    private static MessageView toView(Message message) {
        return MessageConverter.toView(message);
    }

    private static MessageRef toRef(Message message) {
        return MessageConverter.toRef(message);
    }
}
