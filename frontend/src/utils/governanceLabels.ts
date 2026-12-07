import type { Id } from '@/types/api';
import type { AppealTargetType, LoggedInAppealType } from '@/types/appeal';
import type { ReportReason } from '@/types/report';

export const REPORT_REASON_OPTIONS: {
  value: ReportReason;
  label: string;
  description: string;
}[] = [
  { value: 'SPAM', label: '垃圾广告 / 灌水', description: '重复刷屏、无意义水贴或恶意引流' },
  { value: 'ADVERTISEMENT', label: '违规推广', description: '未经许可的商业推广或灰产引流信息' },
  { value: 'ABUSE', label: '辱骂 / 人身攻击', description: '恶意攻击、侮辱诽谤、骚扰他人' },
  { value: 'PORNOGRAPHY', label: '色情低俗', description: '色情、低俗擦边等不宜公开传播内容' },
  { value: 'ILLEGAL', label: '违法违规', description: '涉嫌违法犯罪、暴恐违禁或侵权内容' },
  { value: 'OTHER', label: '其他原因', description: '不属于以上分类但违反社区规范的行为' },
];

export const REPORT_REASON_LABELS: Record<string, string> = Object.fromEntries(
  REPORT_REASON_OPTIONS.map((o) => [o.value, o.label]),
);

export const REPORT_TARGET_LABELS: Record<string, string> = {
  POST: '帖子',
  COMMENT: '帖子评论',
  QUESTION: '问题',
  ANSWER: '回答',
  USER: '用户',
  MESSAGE: '私信消息',
  ANSWER_COMMENT: '回答评论',
  QUESTION_COMMENT: '问题评论',
};

export const REPORT_STATUS_META: Record<
  string,
  { label: string; badgeClass: string }
> = {
  PENDING: {
    label: '待受理',
    badgeClass:
      'bg-amber-50 text-amber-700 dark:bg-amber-950/60 dark:text-amber-300',
  },
  ACCEPTED: {
    label: '已受理',
    badgeClass:
      'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/60 dark:text-emerald-300',
  },
  REJECTED: {
    label: '已驳回',
    badgeClass:
      'bg-slate-100 text-slate-600 dark:bg-slate-800 dark:text-slate-300',
  },
};

export const APPEAL_TYPE_LABELS: Record<string, string> = {
  USER_BAN: '账号封禁申诉',
  USER_MUTE: '账号禁言申诉',
  CONTENT_HIDE: '内容隐藏申诉',
  CONTENT_REJECT: '审核驳回申诉',
  CONTENT_DELETE: '内容删除申诉',
};

export const APPEAL_STATUS_META: Record<
  string,
  { label: string; badgeClass: string }
> = {
  PENDING: {
    label: '待受理',
    badgeClass:
      'bg-amber-50 text-amber-700 dark:bg-amber-950/60 dark:text-amber-300',
  },
  PROCESSING: {
    label: '审理中',
    badgeClass:
      'bg-sky-50 text-sky-700 dark:bg-sky-950/60 dark:text-sky-300',
  },
  APPROVED: {
    label: '已通过',
    badgeClass:
      'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/60 dark:text-emerald-300',
  },
  REJECTED: {
    label: '已驳回',
    badgeClass:
      'bg-rose-50 text-rose-700 dark:bg-rose-950/60 dark:text-rose-300',
  },
  WITHDRAWN: {
    label: '已撤回',
    badgeClass:
      'bg-slate-100 text-slate-600 dark:bg-slate-800 dark:text-slate-400',
  },
};

export const RESTORATION_STATUS_LABELS: Record<string, string> = {
  NONE: '未触发恢复',
  RESTORED: '系统已自动恢复',
  ALREADY_RESTORED: '目标此前已恢复',
  MANUAL_REQUIRED: '无法自动恢复（如已删除内容需手动重发）',
  FAILED: '联动恢复异常（请待系统或人工处理）',
};

/** 申诉类型允许的目标类型白名单（与 backend AppealType 对齐）。 */
export const APPEAL_ALLOWED_TARGETS: Record<
  LoggedInAppealType,
  AppealTargetType[]
> = {
  USER_MUTE: ['USER'],
  CONTENT_HIDE: ['POST', 'QUESTION', 'ANSWER'],
  CONTENT_REJECT: ['POST', 'QUESTION', 'ANSWER'],
  CONTENT_DELETE: [
    'POST',
    'QUESTION',
    'ANSWER',
    'COMMENT',
    'ANSWER_COMMENT',
    'QUESTION_COMMENT',
  ],
};

/**
 * 校验举证 URL 是否为后端允许的站内相对路径（以 / 开头，禁止 http(s)://、//、javascript:、data:）。
 */
export function validateSiteRelativeEvidenceUrl(raw: string): string | null {
  const url = raw.trim();
  if (!url) return '举证路径不能为空';
  const lower = url.toLowerCase();
  if (
    lower.startsWith('http://') ||
    lower.startsWith('https://') ||
    lower.startsWith('javascript:') ||
    lower.startsWith('data:') ||
    url.startsWith('//') ||
    !url.startsWith('/')
  ) {
    return '仅支持站内相对路径（以 / 开头，例如 /uploads/...），不允许外链或脚本协议';
  }
  if (url.length > 512) {
    return '举证路径过长（最多 512 字符）';
  }
  return null;
}

/** 根据目标类型、目标 ID 与父内容 contextId 解析可读详情链接。 */
export function resolveGovernanceTargetLink(
  targetType: string,
  targetId: Id,
  contextId?: Id | null,
): string | null {
  switch (targetType) {
    case 'POST':
      return `/posts/${targetId}`;
    case 'COMMENT':
      return contextId ? `/posts/${contextId}#comment-${targetId}` : null;
    case 'QUESTION':
      return `/questions/${targetId}`;
    case 'ANSWER':
      return contextId ? `/questions/${contextId}#answer-${targetId}` : null;
    case 'ANSWER_COMMENT':
      return contextId ? `/questions/${contextId}?answerComment=${targetId}` : null;
    case 'QUESTION_COMMENT':
      return contextId
        ? `/questions/${contextId}?questionComment=${targetId}`
        : null;
    case 'USER':
      return `/users/${targetId}`;
    default:
      return null;
  }
}
