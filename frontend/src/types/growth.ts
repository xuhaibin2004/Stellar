import type { Id } from './api';

export interface ReputationLogItem {
  id: Id;
  action: string;
  label: string;
  delta: number;
  targetType: string | null;
  targetId: Id | null;
  createdAt: string;
}

export interface BadgeView {
  code: string;
  name: string;
  description: string;
  icon: string;
  earned: boolean;
  earnedAt: string | null;
}

export type LeaderboardType = 'reputation' | 'posts' | 'answers' | 'accepted';

export interface LeaderboardItem {
  rank: number;
  userId: Id;
  nickname: string;
  avatarUrl: string | null;
  role: string;
  level: number;
  levelName: string;
  value: number;
}

export interface LeaderboardResponse {
  type: LeaderboardType;
  items: LeaderboardItem[];
}
