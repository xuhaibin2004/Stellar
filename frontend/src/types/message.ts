import type { Id } from './api';

export type MessageStatus = 'NORMAL' | 'RECALLED' | 'DELETED';

export interface MessagePeerBrief {
  id: Id;
  username: string | null;
  nickname: string;
  avatarUrl: string | null;
  role: string | null;
}

export interface ConversationItem {
  id: Id;
  peer: MessagePeerBrief;
  lastMessagePreview: string;
  lastMessageAt: string | null;
  unreadCount: number;
  createdAt: string;
  lastMessageStatus: MessageStatus | null;
  lastMessageSenderId: Id | null;
}

export interface MessageView {
  id: Id;
  conversationId: Id;
  senderId: Id;
  receiverId: Id;
  content: string;
  isDeleted: boolean;
  status: MessageStatus;
  isRecalled: boolean;
  recalledAt: string | null;
  createdAt: string;
}

export interface ConversationDetail {
  conversation: ConversationItem;
  messages: MessageView[];
  hasMore: boolean;
  nextBeforeId: Id | null;
}

export interface StartConversationResponse {
  conversationId: Id;
  message: MessageView;
}

export interface ConversationReadResponse {
  readCount: number;
  unreadCount: number;
}

export interface ConversationHideResponse {
  hidden: boolean;
  cleared: boolean;
  totalUnreadCount: number;
}

export interface MessageDeleteResponse {
  deleted: boolean;
  conversationUnreadCount: number;
  totalUnreadCount: number;
}
