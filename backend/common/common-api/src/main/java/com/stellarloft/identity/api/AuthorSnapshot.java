package com.stellarloft.identity.api;

/**
 * 作者快照：审核策略与配额判定所需的作者画像。
 *
 * <p>由 identity 产出（{@code UserFacade#authorSnapshot}），content 侧只读使用；
 * 因此放在契约层，避免 content 的实现包与 user 的实现包互相看见。
 *
 * @param role                  角色（{@code UserRole} 取值）
 * @param accountAgeDays        注册天数
 * @param publishedContentCount 已发布内容数（帖 + 问 + 答；PENDING / REJECTED 从不计入）
 */
public record AuthorSnapshot(String role, long accountAgeDays, int publishedContentCount) {
}
