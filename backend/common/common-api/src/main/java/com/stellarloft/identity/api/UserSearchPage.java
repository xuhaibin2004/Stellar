package com.stellarloft.identity.api;

import java.util.List;

/**
 * 用户搜索分页结果（identity → content 内部接口）。
 *
 * @param items 当前页用户
 * @param total 命中总数（{@code sort=suggest} 时等于 items.size()）
 */
public record UserSearchPage(List<UserSearchItem> items, long total) {
}
