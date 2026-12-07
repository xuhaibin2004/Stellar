import type { Id } from './api';

export interface FollowResultResponse {
  followed: boolean;
  followerCount: number;
}

export interface FollowUserResponse {
  id: Id;
  username: string;
  nickname: string;
  avatarUrl: string | null;
  bio: string | null;
  followedAt: string;
}

export interface BlockResultResponse {
  blocked: boolean;
}

export interface BlockedUserItem {
  id: Id;
  nickname: string;
  avatarUrl: string | null;
  bio: string | null;
  blockedAt: string;
}
