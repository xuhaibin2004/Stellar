package com.stellarloft.notification.client;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.moderation.api.SensitiveWordConstants;
import com.stellarloft.moderation.api.SensitiveWordSnapshot;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * notification → governance 的词库快照内部 RPC（私信正文的敏感词拦截依赖它）。
 *
 * <p><b>路径来自契约常量</b>：{@link SensitiveWordConstants#SNAPSHOT_PATH} 与服务端的
 * {@code @RequestMapping} 是同一份字面值，改路径不会出现「服务端改了、三个消费端漏改」的联调期 404。
 *
 * <p><b>为什么单独一个 {@code contextId}</b>：Feign 的 {@code contextId} 决定子上下文（以及其中的
 * {@link SensitiveWordFeignSupportConfig}）的复用边界。若与 {@code BlockFeignApi} 共用，
 * 两者的超时与拦截器会互相覆盖。
 *
 * <p><b>为什么只返回 {@code normalizedWord} + {@code matchMode}</b>：见 {@link SensitiveWordSnapshot}
 * 的类注释。快照会经过 Feign 反序列化、可能被链路追踪采样，多带一个字段就多一条泄露路径。
 */
@FeignClient(
        name = "stellar-governance",
        contextId = "notificationSensitiveWordFeignApi",
        path = SensitiveWordConstants.SNAPSHOT_PATH,
        configuration = SensitiveWordFeignSupportConfig.class)
public interface GovernanceSensitiveWordFeignApi {

    /**
     * 拉取词库快照。
     *
     * @param afterVersion 本服务当前的动态词库版本号（无动态词库时为 0；{@code -1} 强制要全量）。
     *                     服务端在「版本未前进」时只读单行版本表就返回 {@code changed=false}，
     *                     不扫词条表——这是 30s 周期对账的常态路径，必须把本地版本传上去，
     *                     否则每一轮都会变成一次全量拉取。
     */
    @GetMapping("/snapshot")
    ApiResponse<SensitiveWordSnapshot> snapshot(
            @RequestParam(SensitiveWordConstants.SNAPSHOT_AFTER_VERSION_PARAM) long afterVersion);
}
