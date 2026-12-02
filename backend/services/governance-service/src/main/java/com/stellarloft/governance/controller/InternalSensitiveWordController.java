package com.stellarloft.governance.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.governance.service.SensitiveWordService;
import com.stellarloft.moderation.api.SensitiveWordConstants;
import com.stellarloft.moderation.api.SensitiveWordSnapshot;
import io.swagger.v3.oas.annotations.Hidden;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 词库快照内部 RPC（供 content / notification / identity 的热更新引擎回源）。
 *
 * <p><b>鉴权只有一层</b>：{@code /internal/**} 在 {@code SecurityConfig} 里 permitAll（避免再被
 * 用户 JWT 拦），由 {@code InternalTokenFilter} 按 {@code X-Internal-Token} 独立把关；
 * 令牌缺省或不匹配一律 fail-closed 401。网关也刻意不暴露 {@code /internal/**}，
 * 因此这条路径只能从内网服务间调用。
 *
 * <p><b>为什么不返回 {@code word} / {@code category} / {@code remark}</b>：快照载荷只带
 * {@code normalizedWord} 与 {@code matchMode}。这个响应会经过 Feign 反序列化、可能被
 * 链路追踪采样，带得越多泄露面越大——而消费端编译自动机根本用不到别的字段。
 *
 * <p><b>一致性</b>：版本号与词条由服务层的同一个 {@code @Transactional(readOnly = true)}
 * 事务读出，在 InnoDB {@code REPEATABLE READ} 下共享一个 ReadView，因此绝不会出现
 * 「拿到 v10 的版本号却混进 v11 半截写入」。
 *
 * <p><b>路径来自契约常量</b>：{@link SensitiveWordConstants#SNAPSHOT_PATH} 同时被
 * {@code content} / {@code notification} / {@code identity} 三个 {@code @FeignClient} 的
 * {@code path} 引用。改路径只需改一处，漏改会在编译期而不是联调期报错。
 */
@Hidden
@RestController
@RequestMapping(SensitiveWordConstants.SNAPSHOT_PATH)
@RequiredArgsConstructor
public class InternalSensitiveWordController {

    private final SensitiveWordService sensitiveWordService;

    /**
     * 拉取快照。
     *
     * @param afterVersion 调用方当前版本；{@code -1}（默认）表示强制要全量。
     *                     版本未前进时服务端只读单行版本表就返回 {@code changed=false}，
     *                     不扫词条表——这是 30s 周期对账的常态路径。
     */
    @GetMapping("/snapshot")
    public ApiResponse<SensitiveWordSnapshot> snapshot(
            @RequestParam(name = SensitiveWordConstants.SNAPSHOT_AFTER_VERSION_PARAM, defaultValue = "-1")
            long afterVersion) {
        return ApiResponse.ok(sensitiveWordService.snapshot(afterVersion));
    }
}
