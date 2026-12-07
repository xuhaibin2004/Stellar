import { describe, expect, it } from 'vitest';
import { resolveNotificationLink } from './notificationLink';

describe('utils/notificationLink — 7 条通知跳转路径全覆盖', () => {
  it('1. DIGEST 且 digestId 非空时跳转摘要详情', () => {
    expect(
      resolveNotificationLink({
        type: 'DIGEST',
        digestId: '9001',
        postId: '10',
      }),
    ).toBe('/notifications/digests/9001');
  });

  it('2a. 问题评论跳转 ?questionComment=', () => {
    expect(
      resolveNotificationLink({
        type: 'COMMENT_QUESTION',
        questionId: '201',
        questionCommentId: '301',
      }),
    ).toBe('/questions/201?questionComment=301');
  });

  it('2b. 回答评论（带 answerId 与不带 answerId）正确拼接参数与锚点', () => {
    expect(
      resolveNotificationLink({
        type: 'ANSWER_COMMENT',
        questionId: '201',
        answerId: '401',
        answerCommentId: '501',
      }),
    ).toBe('/questions/201?answerComment=501#answer-401');

    expect(
      resolveNotificationLink({
        type: 'REPLY_ANSWER_COMMENT',
        questionId: '201',
        answerId: null,
        answerCommentId: '502',
      }),
    ).toBe('/questions/201?answerComment=502');
  });

  it('2c. 问答主贴（含/不含 answerId）正确跳转问题页', () => {
    expect(
      resolveNotificationLink({
        type: 'ANSWER_QUESTION',
        questionId: '201',
        answerId: '401',
      }),
    ).toBe('/questions/201#answer-401');

    expect(
      resolveNotificationLink({
        type: 'MENTION',
        questionId: '201',
        answerId: null,
      }),
    ).toBe('/questions/201');
  });

  it('3. FOLLOW_USER 跳转触发者主页', () => {
    expect(
      resolveNotificationLink({
        type: 'FOLLOW_USER',
        actor: { id: '888' },
      }),
    ).toBe('/users/888');
  });

  it('4. BADGE_EARNED 跳转徽章墙', () => {
    expect(
      resolveNotificationLink({
        type: 'BADGE_EARNED',
      }),
    ).toBe('/badges');
  });

  it('5. 类型包含 APPEAL 时跳转我的申诉', () => {
    expect(
      resolveNotificationLink({
        type: 'APPEAL_RESOLVED',
        postId: '999',
      }),
    ).toBe('/appeals/mine');
  });

  it('6. 帖子与评论锚点跳转', () => {
    expect(
      resolveNotificationLink({
        type: 'REPLY_COMMENT',
        postId: '101',
        commentId: '701',
      }),
    ).toBe('/posts/101#comment-701');

    expect(
      resolveNotificationLink({
        type: 'LIKE_POST',
        postId: '101',
        commentId: null,
      }),
    ).toBe('/posts/101');
  });

  it('7. 无匹配目标时兜底跳转 /notifications', () => {
    expect(
      resolveNotificationLink({
        type: 'SYSTEM',
      }),
    ).toBe('/notifications');
    expect(resolveNotificationLink(null)).toBe('/notifications');
  });
});
