import { get, post, put } from './client';
import type {
  EmailPreferenceResponse,
  EmailSuppressionResponse,
  EmailTestResponse,
  EmailUnsubscribeInfoResponse,
  EmailUnsubscribeResponse,
  EmailUnsubscribeScope,
  UpdateEmailPreferenceRequest,
} from '@/types/email';

/** 获取邮件偏好设置 */
export function getEmailPreferences() {
  return get<EmailPreferenceResponse>('/api/emails/preferences');
}

/** 全量更新邮件偏好（9 字段全量覆盖） */
export function updateEmailPreferences(payload: UpdateEmailPreferenceRequest) {
  return put<EmailPreferenceResponse>('/api/emails/preferences', payload);
}

/** 发送测试邮件 */
export function sendTestEmail() {
  return post<EmailTestResponse>('/api/emails/test');
}

/** 查询本人邮箱投递抑制状态 */
export function getEmailSuppression() {
  return get<EmailSuppressionResponse>('/api/emails/suppression');
}

/** 校验退订令牌（公开只读） */
export function getUnsubscribeInfo(token: string) {
  return get<EmailUnsubscribeInfoResponse>(
    '/api/emails/unsubscribe',
    { token },
    { skipAuth: true },
  );
}

/** 提交确认退订（公开） */
export function confirmUnsubscribe(token: string, scope: EmailUnsubscribeScope) {
  return post<EmailUnsubscribeResponse>(
    '/api/emails/unsubscribe',
    { token, scope },
    { skipAuth: true },
  );
}
