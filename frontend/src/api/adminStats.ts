import { get } from './client';
import type {
  AccountStatsResponse,
  DailyMetricResponse,
  EngagementStatsResponse,
  MailStatsResponse,
  ModerationStatsResponse,
  OverviewResponse,
  QaStatsResponse,
} from '@/types/admin';

/** 站点总量统计（仅 ADMIN） */
export function getStatisticsOverview() {
  return get<OverviewResponse>('/api/admin/statistics/overview');
}

/** 按日趋势（days: 1-90，默认 30；仅 ADMIN） */
export function getStatisticsTrend(days = 30) {
  return get<DailyMetricResponse[]>('/api/admin/statistics/trend', { days });
}

/** 问答质量统计（仅 ADMIN） */
export function getStatisticsQa() {
  return get<QaStatsResponse>('/api/admin/statistics/qa');
}

/** 治理数据统计（仅 ADMIN） */
export function getStatisticsModeration() {
  return get<ModerationStatsResponse>('/api/admin/statistics/moderation');
}

/** 邮件投递健康快照（仅 ADMIN） */
export function getStatisticsMail() {
  return get<MailStatsResponse>('/api/admin/statistics/mail');
}

/** 账号生命周期快照（仅 ADMIN） */
export function getStatisticsAccount() {
  return get<AccountStatsResponse>('/api/admin/statistics/account');
}

/** 互动统计快照（仅 ADMIN） */
export function getStatisticsEngagement() {
  return get<EngagementStatsResponse>('/api/admin/statistics/engagement');
}
