package com.stellarloft.identity.client;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.lexicon.SensitiveWordSnapshotSupplier;
import com.stellarloft.moderation.api.SensitiveWordSnapshot;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * 把治理服务的快照 RPC 适配成 {@code common-web} 的同步 SPI。
 *
 * <p><b>本类刻意极薄</b>：不做重试、不做降级、不打日志、不吞异常。
 * <ul>
 *   <li><b>不吞异常</b>：{@code SensitiveWordSyncCoordinator} 已经统一捕获、限频记 WARN、
 *       保留内存里的旧词库继续拦截、并记一次 {@code failed} 指标。这里再 catch 一次只会
 *       把「治理服务不可达」变成「拉到了空快照」——后者会<b>清空动态词库</b>，
 *       等于一次网络抖动就让全站敏感词失效（注册与改资料会直接放行）。</li>
 *   <li><b>不重试</b>：重试策略属于调度层（启动退避 2s/5s/10s + 30s 对账），
 *       在这里叠加重试会让一次 30s 对账变成 3 次串行 RPC，反而拖长收敛时间。</li>
 *   <li><b>不打日志</b>：协调器已按「updated / unchanged / failed」三态记了指标与日志，
 *       这里再打一遍就是双份噪声。</li>
 * </ul>
 *
 * <p><b>{@code data == null} 与 {@code response == null} 都映射成 {@code Optional.empty()}</b>：
 * 两者的语义都是「本轮不动内核」。注意这与「返回空词表」截然不同——空 {@code Optional}
 * 让协调器走 {@code unchanged} 分支，内核保持原样。
 *
 * <p><b>注册这个 Bean 就是「激活」</b>：{@code SensitiveLexiconConfiguration} 里的协调器用
 * {@code ObjectProvider} 运行时解析本类型；在此之前它是全程惰性的（不建线程、不建 Redis 订阅、
 * 不发 RPC）。因此本类存在与否，就是「这个服务是否消费动态词库」的唯一开关。
 */
@Component
@RequiredArgsConstructor
public class FeignSensitiveWordSnapshotSupplier implements SensitiveWordSnapshotSupplier {

    private final GovernanceSensitiveWordFeignApi api;

    @Override
    public Optional<SensitiveWordSnapshot> fetchIfUpdated(long currentVersion) {
        ApiResponse<SensitiveWordSnapshot> response = api.snapshot(currentVersion);
        return Optional.ofNullable(response == null ? null : response.data());
    }
}
