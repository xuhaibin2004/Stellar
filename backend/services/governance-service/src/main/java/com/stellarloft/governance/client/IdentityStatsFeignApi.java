package com.stellarloft.governance.client;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.stats.IdentityStatsSnapshot;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * identity 域统计快照 Feign 客户端（governance 运营看板）。
 *
 * <p>日期用 {@code String} 而不是 {@code LocalDate}：Feign 没有 Spring MVC 的
 * {@code @DateTimeFormat} 转换链，显式传 ISO 字符串可以避免两端对格式的隐式假设。
 *
 * <p>读超时在 {@code application.yml} 按 contextId 放到 5s（聚合查询比普通单行查询慢），
 * 连接超时沿用全局 1.5s。
 */
@FeignClient(
        name = "stellar-identity",
        contextId = "governanceIdentityStatsFeignApi",
        path = "/internal/statistics",
        configuration = UserFeignSupportConfig.class)
public interface IdentityStatsFeignApi {

    /**
     * @param today     业务日期（{@code yyyy-MM-dd}，调用方时区下的「今天」）
     * @param trendDays 趋势天数；{@code 0} = 不需要趋势
     */
    @GetMapping("/identity")
    ApiResponse<IdentityStatsSnapshot> snapshot(@RequestParam("today") String today,
                                                @RequestParam("trendDays") int trendDays);
}
