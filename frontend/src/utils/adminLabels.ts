import type {
  AdminUserStatus,
  BatchItemOutcomeStatus,
  ModerationActionType,
} from '@/types/admin';
import type {
  AdminAnnouncementStatus,
  ModerationLogTargetType,
  SensitiveWordCategory,
  SensitiveWordMatchMode,
} from '@/types/adminOps';
import type { AnnouncementLevel } from '@/types/announcement';
import type { UserRole } from '@/types/auth';

export const USER_ROLE_META: Record<
  UserRole,
  { label: string; badgeClass: string }
> = {
  USER: {
    label: '普通用户',
    badgeClass:
      'bg-slate-100 text-slate-700 dark:bg-slate-800 dark:text-slate-300',
  },
  MODERATOR: {
    label: '版主',
    badgeClass:
      'bg-sky-50 text-sky-700 dark:bg-sky-950/60 dark:text-sky-300',
  },
  ADMIN: {
    label: '管理员',
    badgeClass:
      'bg-violet-50 text-violet-700 dark:bg-violet-950/60 dark:text-violet-300',
  },
};

export const ADMIN_USER_STATUS_META: Record<
  AdminUserStatus,
  { label: string; badgeClass: string }
> = {
  ACTIVE: {
    label: '正常',
    badgeClass:
      'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/60 dark:text-emerald-300',
  },
  BANNED: {
    label: '封禁中',
    badgeClass:
      'bg-rose-50 text-rose-700 dark:bg-rose-950/60 dark:text-rose-300',
  },
  DISABLED: {
    label: '已停用',
    badgeClass:
      'bg-slate-200 text-slate-700 dark:bg-slate-800 dark:text-slate-400',
  },
};

export const MODERATION_ACTION_LABELS: Record<ModerationActionType, string> = {
  HIDE: '隐藏',
  UNHIDE: '恢复显示',
  LOCK: '锁定',
  UNLOCK: '解锁',
  PIN: '置顶',
  UNPIN: '取消置顶',
  FEATURE: '加精',
  UNFEATURE: '取消加精',
  DELETE: '删除',
};

export const BATCH_OUTCOME_META: Record<
  BatchItemOutcomeStatus | string,
  { label: string; badgeClass: string }
> = {
  RESOLVED: {
    label: '已处置',
    badgeClass:
      'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/60 dark:text-emerald-300',
  },
  CONVERGED: {
    label: '已由关联工单收敛',
    badgeClass:
      'bg-sky-50 text-sky-700 dark:bg-sky-950/60 dark:text-sky-300',
  },
  CONFLICT: {
    label: '已被他人并发处理',
    badgeClass:
      'bg-amber-50 text-amber-700 dark:bg-amber-950/60 dark:text-amber-300',
  },
  FAILED: {
    label: '处理失败',
    badgeClass:
      'bg-rose-50 text-rose-700 dark:bg-rose-950/60 dark:text-rose-300',
  },
};

export const MAIL_OUTBOX_STATUS_META: Record<
  string,
  { label: string; barClass: string; badgeClass: string }
> = {
  pending: {
    label: '待发送',
    barClass: 'bg-slate-400',
    badgeClass:
      'bg-slate-100 text-slate-700 dark:bg-slate-800 dark:text-slate-300',
  },
  sending: {
    label: '发送中',
    barClass: 'bg-sky-500',
    badgeClass:
      'bg-sky-50 text-sky-700 dark:bg-sky-950/60 dark:text-sky-300',
  },
  sent: {
    label: '已送达',
    barClass: 'bg-emerald-500',
    badgeClass:
      'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/60 dark:text-emerald-300',
  },
  failed: {
    label: '投递失败',
    barClass: 'bg-rose-500',
    badgeClass:
      'bg-rose-50 text-rose-700 dark:bg-rose-950/60 dark:text-rose-300',
  },
  skipped: {
    label: '已跳过（退订/抑制/免打扰）',
    barClass: 'bg-amber-400',
    badgeClass:
      'bg-amber-50 text-amber-700 dark:bg-amber-950/60 dark:text-amber-300',
  },
};

export const MAIL_CATEGORY_LABELS: Record<string, string> = {
  COMMENT: '评论与回复',
  MENTION: '@提醒',
  QA: '问答互动',
  FOLLOW: '关注通知',
  DIGEST: '通知摘要',
  SECURITY: '账号与安全',
  TEST: '测试邮件',
};

export const EXPORT_STATS_STATUS_LABELS: Record<string, string> = {
  pending: '排队中',
  running: '打包中',
  completed: '已完成',
  failed: '已失败',
};

export const LOGIN_AUDIT_RESULT_META: Record<
  string,
  { label: string; badgeClass: string }
> = {
  SUCCESS: {
    label: '登录成功',
    badgeClass:
      'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/60 dark:text-emerald-300',
  },
  CHALLENGE: {
    label: '等待两步验证',
    badgeClass:
      'bg-sky-50 text-sky-700 dark:bg-sky-950/60 dark:text-sky-300',
  },
  FAILED: {
    label: '登录失败',
    badgeClass:
      'bg-amber-50 text-amber-700 dark:bg-amber-950/60 dark:text-amber-300',
  },
  BLOCKED: {
    label: '登录被拦截',
    badgeClass:
      'bg-rose-50 text-rose-700 dark:bg-rose-950/60 dark:text-rose-300',
  },
  RATE_LIMITED: {
    label: '触发限流',
    badgeClass:
      'bg-rose-50 text-rose-700 dark:bg-rose-950/60 dark:text-rose-300',
  },
};

export const REPUTATION_LEVEL_LABELS: Record<string, string> = {
  L1: 'L1 · 初来乍到',
  L2: 'L2 · 见习成员',
  L3: 'L3 · 正式成员',
  L4: 'L4 · 资深成员',
  L5: 'L5 · 技术专家',
  L6: 'L6 · 社区元老',
};

/** 账号当前是否处于有效禁言中（排除已过期的 mutedUntil）。 */
export function isActivelyMuted(mutedUntil?: string | null): boolean {
  if (!mutedUntil) return false;
  const ts = new Date(mutedUntil).getTime();
  return !Number.isNaN(ts) && ts > Date.now();
}

// ============================================================================
// Phase 4B 运营配置后台标签映射
// ============================================================================

export const ANNOUNCEMENT_LEVEL_META: Record<
  AnnouncementLevel,
  { label: string; badgeClass: string }
> = {
  NORMAL: {
    label: '常规公告',
    badgeClass:
      'bg-slate-100 text-slate-700 dark:bg-slate-800 dark:text-slate-300',
  },
  IMPORTANT: {
    label: '重要公告',
    badgeClass:
      'bg-amber-50 text-amber-700 dark:bg-amber-950/60 dark:text-amber-300',
  },
};

export const ANNOUNCEMENT_STATUS_META: Record<
  AdminAnnouncementStatus,
  { label: string; badgeClass: string }
> = {
  DRAFT: {
    label: '草稿',
    badgeClass:
      'bg-slate-100 text-slate-700 dark:bg-slate-800 dark:text-slate-300',
  },
  SCHEDULED: {
    label: '待定时发布',
    badgeClass:
      'bg-sky-50 text-sky-700 dark:bg-sky-950/60 dark:text-sky-300',
  },
  PUBLISHED: {
    label: '已发布',
    badgeClass:
      'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/60 dark:text-emerald-300',
  },
  ARCHIVED: {
    label: '已归档',
    badgeClass:
      'bg-amber-50 text-amber-700 dark:bg-amber-950/60 dark:text-amber-300',
  },
};

export const SENSITIVE_WORD_CATEGORY_OPTIONS: {
  value: SensitiveWordCategory;
  label: string;
  badgeClass: string;
}[] = [
  {
    value: 'ABUSE',
    label: '辱骂攻击',
    badgeClass:
      'bg-rose-50 text-rose-700 dark:bg-rose-950/60 dark:text-rose-300',
  },
  {
    value: 'PORNOGRAPHY',
    label: '色情低俗',
    badgeClass:
      'bg-pink-50 text-pink-700 dark:bg-pink-950/60 dark:text-pink-300',
  },
  {
    value: 'ILLEGAL',
    label: '违法违规',
    badgeClass:
      'bg-red-100 text-red-800 dark:bg-red-950/70 dark:text-red-300',
  },
  {
    value: 'ADVERTISEMENT',
    label: '推广广告',
    badgeClass:
      'bg-amber-50 text-amber-700 dark:bg-amber-950/60 dark:text-amber-300',
  },
  {
    value: 'SPAM',
    label: '垃圾灌水',
    badgeClass:
      'bg-slate-100 text-slate-700 dark:bg-slate-800 dark:text-slate-300',
  },
  {
    value: 'OTHER',
    label: '其他风险',
    badgeClass:
      'bg-violet-50 text-violet-700 dark:bg-violet-950/60 dark:text-violet-300',
  },
];

export const SENSITIVE_WORD_CATEGORY_META: Record<
  string,
  { label: string; badgeClass: string }
> = Object.fromEntries(
  SENSITIVE_WORD_CATEGORY_OPTIONS.map((item) => [
    item.value,
    { label: item.label, badgeClass: item.badgeClass },
  ]),
);

export const SENSITIVE_WORD_MATCH_MODE_LABELS: Record<
  SensitiveWordMatchMode,
  string
> = {
  CONTAINS: '子串包含（严格）',
  WHOLE_WORD: '整词边界（防误杀英文）',
};

export const SENSITIVE_WORD_SOURCE_LABELS: Record<string, string> = {
  MANUAL: '手动录入',
  IMPORT: '批量导入',
};

export const ADMIN_LOG_STATUS_META: Record<
  string,
  { label: string; badgeClass: string }
> = {
  SUCCESS: {
    label: '执行成功',
    badgeClass:
      'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/60 dark:text-emerald-300',
  },
  FAILED: {
    label: '对账失败',
    badgeClass:
      'bg-rose-50 text-rose-700 dark:bg-rose-950/60 dark:text-rose-300',
  },
  UNKNOWN: {
    label: '状态未知',
    badgeClass:
      'bg-amber-50 text-amber-700 dark:bg-amber-950/60 dark:text-amber-300',
  },
  PENDING: {
    label: '执行中',
    badgeClass:
      'bg-slate-100 text-slate-700 dark:bg-slate-800 dark:text-slate-300',
  },
};

export const MODERATION_TARGET_TYPE_OPTIONS: {
  value: ModerationLogTargetType;
  label: string;
}[] = [
  { value: 'POST', label: '帖子（POST）' },
  { value: 'QUESTION', label: '问题（QUESTION）' },
  { value: 'ANSWER', label: '回答（ANSWER）' },
  { value: 'COMMENT', label: '帖子评论（COMMENT）' },
  { value: 'QUESTION_COMMENT', label: '问题评论（QUESTION_COMMENT）' },
  { value: 'ANSWER_COMMENT', label: '回答评论（ANSWER_COMMENT）' },
  { value: 'USER', label: '用户（USER）' },
  { value: 'MESSAGE', label: '私信（MESSAGE）' },
  { value: 'REPORT', label: '举报工单（REPORT）' },
  { value: 'APPEAL', label: '申诉工单（APPEAL）' },
  { value: 'ANNOUNCEMENT', label: '公告（ANNOUNCEMENT）' },
  { value: 'BOARD', label: '板块（BOARD）' },
  { value: 'TAG', label: '标签（TAG）' },
  { value: 'BADGE', label: '徽章（BADGE）' },
  { value: 'SENSITIVE_WORD', label: '敏感词库（SENSITIVE_WORD）' },
  { value: 'LOG', label: '日志操作（LOG）' },
];

export const MODERATION_TARGET_TYPE_LABELS: Record<string, string> =
  Object.fromEntries(
    MODERATION_TARGET_TYPE_OPTIONS.map((item) => [item.value, item.label]),
  );

export const ADMIN_LOG_ACTION_GROUPS: {
  groupLabel: string;
  options: { value: string; label: string }[];
}[] = [
  {
    groupLabel: '按动作类别筛选',
    options: [
      { value: 'REPORT', label: '全部举报动作（REPORT）' },
      { value: 'CONTENT', label: '全部内容处置与审核（CONTENT）' },
      { value: 'USER', label: '全部用户处罚与安全运维（USER）' },
      { value: 'ANNOUNCEMENT', label: '全部公告管理动作（ANNOUNCEMENT）' },
      { value: 'TAXONOMY', label: '全部板块与标签动作（TAXONOMY）' },
      { value: 'BADGE', label: '全部徽章颁撤与配置（BADGE）' },
      { value: 'SENSITIVE_WORD', label: '全部敏感词词库动作（SENSITIVE_WORD）' },
      { value: 'APPEAL', label: '全部申诉审理动作（APPEAL）' },
      { value: 'LOG', label: '全部日志操作（LOG）' },
    ],
  },
  {
    groupLabel: '举报与申诉动作',
    options: [
      { value: 'REPORT_RESOLVE', label: '举报工单受理/驳回（REPORT_RESOLVE）' },
      { value: 'REPORT_AUTO_CONVERGE', label: '同目标举报自动收敛（REPORT_AUTO_CONVERGE）' },
      { value: 'APPEAL_APPROVE', label: '申诉核准通过（APPEAL_APPROVE）' },
      { value: 'APPEAL_REJECT', label: '申诉驳回（APPEAL_REJECT）' },
    ],
  },
  {
    groupLabel: '内容审核与处置动作',
    options: [
      { value: 'POST_APPROVE', label: '帖子审核通过（POST_APPROVE）' },
      { value: 'POST_REJECT', label: '帖子审核驳回（POST_REJECT）' },
      { value: 'POST_PIN', label: '帖子置顶（POST_PIN）' },
      { value: 'POST_UNPIN', label: '帖子取消置顶（POST_UNPIN）' },
      { value: 'POST_FEATURE', label: '帖子加精（POST_FEATURE）' },
      { value: 'POST_UNFEATURE', label: '帖子取消加精（POST_UNFEATURE）' },
      { value: 'POST_HIDE', label: '帖子隐藏（POST_HIDE）' },
      { value: 'POST_UNHIDE', label: '帖子恢复显示（POST_UNHIDE）' },
      { value: 'POST_LOCK', label: '帖子锁定（POST_LOCK）' },
      { value: 'POST_UNLOCK', label: '帖子解锁（POST_UNLOCK）' },
      { value: 'POST_DELETE', label: '帖子删除（POST_DELETE）' },
      { value: 'QUESTION_APPROVE', label: '问题审核通过（QUESTION_APPROVE）' },
      { value: 'QUESTION_REJECT', label: '问题审核驳回（QUESTION_REJECT）' },
      { value: 'QUESTION_PIN', label: '问题置顶（QUESTION_PIN）' },
      { value: 'QUESTION_UNPIN', label: '问题取消置顶（QUESTION_UNPIN）' },
      { value: 'QUESTION_FEATURE', label: '问题加精（QUESTION_FEATURE）' },
      { value: 'QUESTION_UNFEATURE', label: '问题取消加精（QUESTION_UNFEATURE）' },
      { value: 'QUESTION_HIDE', label: '问题隐藏（QUESTION_HIDE）' },
      { value: 'QUESTION_UNHIDE', label: '问题恢复显示（QUESTION_UNHIDE）' },
      { value: 'QUESTION_LOCK', label: '问题锁定（QUESTION_LOCK）' },
      { value: 'QUESTION_UNLOCK', label: '问题解锁（QUESTION_UNLOCK）' },
      { value: 'QUESTION_DELETE', label: '问题删除（QUESTION_DELETE）' },
      { value: 'ANSWER_APPROVE', label: '回答审核通过（ANSWER_APPROVE）' },
      { value: 'ANSWER_REJECT', label: '回答审核驳回（ANSWER_REJECT）' },
      { value: 'ANSWER_HIDE', label: '回答隐藏（ANSWER_HIDE）' },
      { value: 'ANSWER_UNHIDE', label: '回答恢复显示（ANSWER_UNHIDE）' },
      { value: 'ANSWER_DELETE', label: '回答删除（ANSWER_DELETE）' },
      { value: 'COMMENT_DELETE', label: '帖子评论删除（COMMENT_DELETE）' },
      { value: 'QUESTION_COMMENT_DELETE', label: '问题评论删除（QUESTION_COMMENT_DELETE）' },
      { value: 'ANSWER_COMMENT_DELETE', label: '回答评论删除（ANSWER_COMMENT_DELETE）' },
      { value: 'MESSAGE_DELETE', label: '违规私信删除（MESSAGE_DELETE）' },
    ],
  },
  {
    groupLabel: '用户处罚与安全运维',
    options: [
      { value: 'USER_BAN', label: '用户封禁（USER_BAN）' },
      { value: 'USER_UNBAN', label: '用户解封（USER_UNBAN）' },
      { value: 'USER_AUTO_UNBAN', label: '系统到期解封（USER_AUTO_UNBAN）' },
      { value: 'USER_MUTE', label: '用户禁言（USER_MUTE）' },
      { value: 'USER_UNMUTE', label: '解除禁言（USER_UNMUTE）' },
      { value: 'USER_AUTO_UNMUTE', label: '系统到期解禁（USER_AUTO_UNMUTE）' },
      { value: 'USER_ROLE_CHANGE', label: '用户角色变更（USER_ROLE_CHANGE）' },
      { value: 'USER_DISABLE', label: '停用账号（USER_DISABLE）' },
      { value: 'USER_ENABLE', label: '启用账号（USER_ENABLE）' },
      { value: 'USER_REPUTATION_ADJUST', label: '人工调整声望（USER_REPUTATION_ADJUST）' },
      { value: 'USER_2FA_RESET', label: '重置两步验证（USER_2FA_RESET）' },
      { value: 'USER_2FA_REQUIRED', label: '开启强制两步验证（USER_2FA_REQUIRED）' },
      { value: 'USER_2FA_UNREQUIRED', label: '取消强制两步验证（USER_2FA_UNREQUIRED）' },
      { value: 'USER_FORCE_LOGOUT', label: '强制全设备下线（USER_FORCE_LOGOUT）' },
    ],
  },
  {
    groupLabel: '运营与系统配置',
    options: [
      { value: 'BOARD_CREATE', label: '创建板块（BOARD_CREATE）' },
      { value: 'BOARD_UPDATE', label: '编辑板块（BOARD_UPDATE）' },
      { value: 'BOARD_ACTIVATE', label: '启用板块（BOARD_ACTIVATE）' },
      { value: 'BOARD_DEACTIVATE', label: '停用板块（BOARD_DEACTIVATE）' },
      { value: 'TAG_CREATE', label: '创建标签（TAG_CREATE）' },
      { value: 'TAG_RENAME', label: '编辑/改名标签（TAG_RENAME）' },
      { value: 'TAG_ACTIVATE', label: '启用标签（TAG_ACTIVATE）' },
      { value: 'TAG_DEACTIVATE', label: '停用标签（TAG_DEACTIVATE）' },
      { value: 'TAG_ALIAS_ADD', label: '新增标签别名（TAG_ALIAS_ADD）' },
      { value: 'TAG_ALIAS_REMOVE', label: '删除标签别名（TAG_ALIAS_REMOVE）' },
      { value: 'TAG_MERGE', label: '合并标签（TAG_MERGE）' },
      { value: 'TAG_DELETE', label: '删除空标签（TAG_DELETE）' },
      { value: 'BADGE_CREATE', label: '创建徽章（BADGE_CREATE）' },
      { value: 'BADGE_UPDATE', label: '编辑徽章（BADGE_UPDATE）' },
      { value: 'BADGE_DELETE', label: '删除徽章（BADGE_DELETE）' },
      { value: 'BADGE_GRANT', label: '手动授予徽章（BADGE_GRANT）' },
      { value: 'BADGE_REVOKE', label: '手动撤销徽章（BADGE_REVOKE）' },
      { value: 'ANNOUNCEMENT_CREATE', label: '创建公告（ANNOUNCEMENT_CREATE）' },
      { value: 'ANNOUNCEMENT_UPDATE', label: '编辑公告（ANNOUNCEMENT_UPDATE）' },
      { value: 'ANNOUNCEMENT_SCHEDULE', label: '定时发布排期（ANNOUNCEMENT_SCHEDULE）' },
      { value: 'ANNOUNCEMENT_SCHEDULE_CANCEL', label: '取消公告排期（ANNOUNCEMENT_SCHEDULE_CANCEL）' },
      { value: 'ANNOUNCEMENT_PUBLISH', label: '发布公告（ANNOUNCEMENT_PUBLISH）' },
      { value: 'ANNOUNCEMENT_AUTO_PUBLISH', label: '公告到点自动发布（ANNOUNCEMENT_AUTO_PUBLISH）' },
      { value: 'ANNOUNCEMENT_ARCHIVE', label: '归档公告（ANNOUNCEMENT_ARCHIVE）' },
      { value: 'ANNOUNCEMENT_DELETE', label: '删除公告（ANNOUNCEMENT_DELETE）' },
      { value: 'SENSITIVE_WORD_CREATE', label: '新增敏感词（SENSITIVE_WORD_CREATE）' },
      { value: 'SENSITIVE_WORD_UPDATE', label: '编辑敏感词（SENSITIVE_WORD_UPDATE）' },
      { value: 'SENSITIVE_WORD_ACTIVATE', label: '启用敏感词（SENSITIVE_WORD_ACTIVATE）' },
      { value: 'SENSITIVE_WORD_DEACTIVATE', label: '停用敏感词（SENSITIVE_WORD_DEACTIVATE）' },
      { value: 'SENSITIVE_WORD_DELETE', label: '删除敏感词（SENSITIVE_WORD_DELETE）' },
      { value: 'SENSITIVE_WORD_BATCH_IMPORT', label: '批量导入敏感词（SENSITIVE_WORD_BATCH_IMPORT）' },
      { value: 'SENSITIVE_WORD_RELOAD', label: '手动重载词库（SENSITIVE_WORD_RELOAD）' },
      { value: 'ADMIN_LOG_EXPORT', label: '导出治理日志（ADMIN_LOG_EXPORT）' },
    ],
  },
];

export const ADMIN_LOG_ACTION_LABELS: Record<string, string> =
  Object.fromEntries(
    ADMIN_LOG_ACTION_GROUPS.slice(1).flatMap((group) =>
      group.options.map((item) => [
        item.value,
        item.label.replace(/（[A-Z0-9_]+）$/, ''),
      ]),
    ),
  );

export const SUPPRESSION_REASON_LABELS: Record<string, string> = {
  BOUNCE_PERMANENT: '永久硬退信',
};
