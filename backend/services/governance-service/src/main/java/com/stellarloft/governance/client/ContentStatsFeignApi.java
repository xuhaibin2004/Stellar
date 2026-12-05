package com.stellarloft.governance.client;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.stats.ContentStatsSnapshot;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** content 域统计快照 Feign 客户端（governance 运营看板）。日期语义同 {@link IdentityStatsFeignApi}。 */
@FeignClient(
        name = "stellar-content",
        contextId = "governanceContentStatsFeignApi",
        path = "/internal/statistics",
        configuration = UserFeignSupportConfig.class)
public interface ContentStatsFeignApi {

    /**
     * @param today     业务日期（{@code yyyy-MM-dd}）
     * @param trendDays 趋势天数；{@code 0} = 不需要趋势
     */
    @GetMapping("/content")
    ApiResponse<ContentStatsSnapshot> snapshot(@RequestParam("today") String today,
                                               @RequestParam("trendDays") int trendDays);
}
