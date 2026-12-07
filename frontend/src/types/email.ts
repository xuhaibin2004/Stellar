/** 邮件通知偏好响应（GET /api/emails/preferences）。 */
export interface EmailPreferenceResponse {
  enabled: boolean;
  email: string | null;
  emailAvailable: boolean;
  commentEnabled: boolean;
  mentionEnabled: boolean;
  qaEnabled: boolean;
  followEnabled: boolean;
  digestEnabled: boolean;
  quietEnabled: boolean;
  /** HH:mm 格式（Asia/Shanghai） */
  quietStart: string;
  /** HH:mm 格式（Asia/Shanghai） */
  quietEnd: string;
  lastSentAt: string | null;
}

/** 更新邮件偏好请求体（9 字段全量覆盖）。 */
export interface UpdateEmailPreferenceRequest {
  enabled: boolean;
  commentEnabled: boolean;
  mentionEnabled: boolean;
  qaEnabled: boolean;
  followEnabled: boolean;
  digestEnabled: boolean;
  quietEnabled: boolean;
  quietStart: string;
  quietEnd: string;
}

export interface EmailTestResponse {
  queued: boolean;
}

export interface EmailSuppressionResponse {
  suppressed: boolean;
  reason: string | null;
  createdAt: string | null;
}

export interface EmailUnsubscribeInfoResponse {
  valid: boolean;
  category: string | null;
  categoryLabel: string | null;
  emailMasked: string | null;
  alreadyUsed: boolean;
}

export type EmailUnsubscribeScope = 'CATEGORY' | 'ALL';

export interface EmailUnsubscribeResponse {
  unsubscribed: boolean;
  category: string | null;
  scope: EmailUnsubscribeScope | string | null;
  reason: 'INVALID' | 'EXPIRED' | 'USED' | string | null;
}
