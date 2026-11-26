package com.stellarloft.content.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * 通知事件转发线程池（镜像 notification 的 {@code notificationExecutor} 形态）。
 *
 * <p>转发是 fire-and-forget 短任务，线程数保守（core 1 / max 4）；CallerRunsPolicy 让队列
 * 打满时由发布线程兜底，通知不丢、业务最多慢一次 Feign 调用。
 */
@Configuration
@EnableAsync
public class EventForwardConfig {

    @Bean("eventForwardExecutor")
    public Executor eventForwardExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(16);
        executor.setQueueCapacity(2048);
        executor.setThreadNamePrefix("event-fwd-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        // 优雅停机：等在途转发完成，避免关闭时丢通知事件
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(10);
        executor.initialize();
        return executor;
    }

    /** 异步同步作者计数 / 声望 / 徽章至 identity-service，彻底移出内容写入事务（PERF-01） */
    @Bean("userSyncExecutor")
    public Executor userSyncExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(8);
        executor.setMaxPoolSize(32);
        executor.setQueueCapacity(4096);
        executor.setThreadNamePrefix("user-sync-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(10);
        executor.initialize();
        return executor;
    }
}
