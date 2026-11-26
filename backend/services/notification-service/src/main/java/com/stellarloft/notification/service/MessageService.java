package com.stellarloft.notification.service;

import com.stellarloft.common.api.PageResult;
import com.stellarloft.notification.vo.ConversationItem;
import com.stellarloft.notification.vo.ConversationReadResponse;
import com.stellarloft.notification.vo.MessageRef;
import com.stellarloft.notification.vo.MessageView;
import com.stellarloft.notification.vo.StartConversationResponse;

/**
 * 私信服务：会话与消息的读写统一走一个接口（避免调用方同时注入两个 Service）。
 *
 * <p>隐私第一：会话与消息只对两位参与者可见，非参与者一律 404（不泄漏会话存在性）；
 * 管理员没有浏览会话的接口，只能通过举报快照触达单条消息。
 */
public interface MessageService {

    /** 我的会话列表，按最后消息时间倒序；unreadCount 直接读计数器，不逐会话 COUNT */
    PageResult<ConversationItem> listConversations(Long userId, int page, int pageSize);

    /** 会话详情 + 消息游标页（beforeId 游标，聊天场景页码会漂移）；非参与者 → 404 */
    ConversationDetail getConversation(Long userId, Long conversationId, Long beforeId, int pageSize);

    /** 在既有会话内发送消息；校验链见实现类 */
    MessageView send(Long userId, Long conversationId, String content);

    /** 发起会话（发第一条消息即建会话；已有会话直接复用）；返回会话 ID 与第一条消息 */
    StartConversationResponse start(Long senderId, Long receiverId, String content);

    /** 标记该会话对我已读（幂等）；返回实际条数与全站私信未读总数 */
    ConversationReadResponse markRead(Long userId, Long conversationId);

    /** 当前用户全站私信未读总数（各会话该侧计数之和） */
    int countUnread(Long userId);

    /** 举报快照：仅会话双方可读；非参与者 / 已删除 → 20004（不泄漏消息存在性） */
    MessageRef reportRef(Long messageId, Long reporterId);

    /** 管理端引用：不校验参与者（管理员删除前的角色校验依据） */
    MessageRef adminRef(Long messageId);

    /** 管理员删除：软删为 DELETED（内容保留供审计）；若为会话最后一条则同步改预览；重复删除 → 20005 */
    void adminDelete(Long messageId);
}