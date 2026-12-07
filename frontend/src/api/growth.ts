import { get } from './client';
import type { Id, PageResult } from '@/types/api';
import type {
  BadgeView,
  LeaderboardResponse,
  LeaderboardType,
  ReputationLogItem,
} from '@/types/growth';

/** 用户声望明细分页列表。 */
export function listUserReputationLogs(userId: Id, page = 1, pageSize = 10) {
  return get<PageResult<ReputationLogItem>>(
    `/api/users/${userId}/reputation`,
    { page, pageSize },
  );
}

/** 徽章墙 / 图鉴（传 userId 时返回对应用户的持有状态）。 */
export function listBadges(userId?: Id) {
  return get<BadgeView[]>('/api/badges', userId ? { userId } : undefined);
}

/** 社区排行榜（reputation / posts / answers / accepted）。 */
export function getLeaderboard(type: LeaderboardType = 'reputation', limit = 20) {
  return get<LeaderboardResponse>('/api/leaderboard', { type, limit });
}
