import type { Id } from './api';
import type { UserRole } from './auth';

/** 当前登录用户（GET /api/users/me）。 */
export interface CurrentUser {
  id: Id;
  username: string;
  nickname: string;
  email?: string | null;
  avatarUrl: string | null;
  role: UserRole;
  bio: string | null;
  techTags: string[];
  /** 邮箱是否已验证 */
  emailVerified?: boolean | null;
  createdAt?: string;
}

/** 公开个人主页（UserProfileResponse）：不含 email / phone / status 等敏感字段；拉黑对方时壳页统计/声望字段为 null。 */
export interface UserProfile {
  id: Id;
  username: string;
  nickname: string;
  avatarUrl: string | null;
  bio: string | null;
  role: UserRole;
  techTags: string[];
  postCount: number | null;
  answerCount: number | null;
  questionCount: number | null;
  likeReceivedCount: number | null;
  followerCount: number | null;
  followingCount: number | null;
  /** 当前查看者是否已关注该用户；游客与本人恒 false */
  followed: boolean;
  createdAt: string;
  /** 声望值（拉黑壳页为 null） */
  reputation: number | null;
  /** 声望等级号（1-6，拉黑壳页为 null） */
  level: number | null;
  /** 等级名，如「正式成员」（拉黑壳页为 null） */
  levelName: string | null;
  /** 下一级声望门槛；满级或拉黑壳页为 null */
  nextLevelReputation: number | null;
  /** 当前查看者是否已拉黑该用户 */
  blocked: boolean;
}

/** 资料更新请求体（PUT /api/users/me）。 */
export interface UpdateProfileRequest {
  nickname: string;
  bio: string;
  techTags: string[];
}

/** 头像上传返回。 */
export interface AvatarUploadResult {
  /** 头像相对路径，如 /uploads/avatars/xxx.png */
  avatarUrl: string;
}
