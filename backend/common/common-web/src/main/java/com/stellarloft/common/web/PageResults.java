package com.stellarloft.common.web;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.stellarloft.common.api.PageResult;

/**
 * {@code PageResult} 与持久化分页对象之间的适配器。
 *
 * <p>为什么不在 common-api 里保留 {@code PageResult.from(IPage)}：契约模块必须零框架依赖，
 * MyBatis-Plus 的 {@code IPage} 属于 Web/持久化技术栈，适配职责放在 common-web。
 */
public final class PageResults {

    private PageResults() {
    }

    /** 将 MyBatis-Plus 的 IPage 转为统一分页结构（records/total/current/size 一一对应） */
    public static <T> PageResult<T> from(IPage<T> page) {
        return new PageResult<>(page.getRecords(), (int) page.getTotal(), (int) page.getCurrent(), (int) page.getSize());
    }
}
