import { del, get, post } from './client';
import type { Id, PageResult } from '@/types/api';
import type {
  ConversationDetail,
  ConversationHideResponse,
  ConversationItem,
  ConversationReadResponse,
  MessageDeleteResponse,
  MessageView,
  StartConversationResponse,
} from '@/types/message';
import type { UnreadCountResponse } from '@/types/notification';

/** 私信会话列表。 */
export function listConversations(page = 1, pageSize = 10) {
  return get<PageResult<ConversationItem>>('/api/conversations', {
    page,
    pageSize,
  });
}

/** 获取会话详情与消息游标分页（倒序返回）。 */
export function getConversationMessages(
  conversationId: Id,
  beforeId?: Id,
  pageSize = 30,
) {
  return get<ConversationDetail>(
    `/api/conversations/${conversationId}/messages`,
    { beforeId, pageSize },
  );
}

/** 在已有会话内发送私信。 */
export function sendMessage(conversationId: Id, content: string) {
  return post<MessageView>(`/api/conversations/${conversationId}/messages`, {
    content,
  });
}

/** 标记会话已读。 */
export function markConversationRead(conversationId: Id) {
  return post<ConversationReadResponse>(
    `/api/conversations/${conversationId}/read`,
  );
}

/** 隐藏会话（可选清空本侧历史记录）。 */
export function hideConversation(conversationId: Id, clearHistory = true) {
  return del<ConversationHideResponse>(
    `/api/conversations/${conversationId}`,
    { query: { clearHistory } },
  );
}

/** 发起新会话（发送首条私信）。 */
export function startConversation(receiverId: Id, content: string) {
  return post<StartConversationResponse>('/api/messages', {
    receiverId,
    content,
  });
}

/** 撤回自己发送的消息（120 秒窗口内）。 */
export function recallMessage(messageId: Id) {
  return post<MessageView>(`/api/messages/${messageId}/recall`);
}

/** 单向删除单条消息（仅从己方视图隐藏）。 */
export function deleteMessageForMe(messageId: Id) {
  return del<MessageDeleteResponse>(`/api/messages/${messageId}`);
}

/** 获取全站私信未读总数。 */
export function getMessageUnreadCount() {
  return get<UnreadCountResponse>('/api/messages/unread-count');
}
