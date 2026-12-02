package com.stellarloft.content.support.view;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Redis 浏览计数 Lua 脚本的契约测试（离线环境：无真实 Redis / Lua 执行器）。
 *
 * <p>覆盖两类契约：
 * <ol>
 *   <li><b>参数位</b>：Java 侧传入的 ARGV 个数必须与脚本使用的 {@code ARGV[n]} 索引集合一致，
 *       避免「脚本读 ARGV[5]、Java 只传 4 个」这类错位（原 {@code renew} 单 Key 错位即此类）。</li>
 *   <li><b>租约时间戳语义</b>：{@code KEYS[3]} 必须写入 {@code leaseUntil = now + leaseMs}，
 *       守卫必须与 {@code now} 比较，绝不能把 {@code now} 当到期时间写入。</li>
 * </ol>
 *
 * <p>真实 Redis 冒烟命令见交付报告（单机与 Cluster 各一组）。
 */
class RedisViewCounterLuaContractTest {

    private static final Pattern ARGV_INDEX = Pattern.compile("ARGV\\[(\\d+)]");

    @Test
    void claimLuaReadsExactlyFiveArgvAndWritesLeaseUntil() {
        String lua = RedisViewCounter.CLAIM_LUA;

        // 参数位：脚本只使用 ARGV[1..5]，Java 侧必须正好传 5 个
        assertThat(argvIndexes(lua)).containsExactly(1, 2, 3, 4, 5);
        assertThat(lua).contains("local now = tonumber(ARGV[4])");
        assertThat(lua).contains("local leaseUntil = tonumber(ARGV[5])");

        // 回归：租约键曾被写入 ARGV[4]（= now），使 tonumber(lease) > now 恒为假
        assertThat(lua).doesNotContain("KEYS[3], ARGV[4]");

        // 三个分支（首次认领 / 回执损坏重建 / 租约接管）都要写 leaseUntil 并刷新 TTL
        assertThat(countOf(lua, "KEYS[3], string.format('%d', leaseUntil)")).isEqualTo(3);
        assertThat(countOf(lua, "KEYS[3], string.format('%d', leaseUntil - now)")).isEqualTo(3);

        // 互斥守卫必须与 now 比较，租约有效期内阻断并发抢占
        assertThat(lua).contains("if lease and tonumber(lease) > now then");
        assertThat(lua).contains("return ''");
    }

    @Test
    void claimLuaNeverWritesCurrentTimeIntoLeaseKey() {
        String lua = RedisViewCounter.CLAIM_LUA;

        int inspected = 0;
        for (String line : lua.lines().toList()) {
            String code = line.trim();
            if (code.startsWith("--") || !code.contains("KEYS[3]") || !code.contains("'SET'")) {
                continue;
            }
            inspected++;
            assertThat(code).as("租约键只能写 leaseUntil: %s", code)
                    .contains("leaseUntil")
                    .doesNotContainPattern("\\bnow\\b");
        }
        // 三个写入点都必须被检查到，避免筛选条件写错导致空跑
        assertThat(inspected).isEqualTo(3);
    }

    @Test
    void renewLuaChecksReceiptAndWritesNewLeaseUntil() {
        String lua = RedisViewCounter.RENEW_LUA;

        // 参数位：ARGV[1]=token、ARGV[2]=leaseUntil、ARGV[3]=leaseMs、ARGV[4]=countTtlMs
        assertThat(argvIndexes(lua)).containsExactly(1, 2, 3, 4);
        // KEYS[1] 必须是 receipt（token 前缀校验），KEYS[2] 是 lease
        assertThat(lua).contains("local receipt = redis.call('GET', KEYS[1])");
        assertThat(lua).contains("redis.call('SET', KEYS[2], ARGV[2])");
        assertThat(lua).contains("redis.call('PEXPIRE', KEYS[2], ARGV[3])");
        // receipt 也要续期，避免 receipt 先于租约过期导致后续 ack 失败
        assertThat(lua).contains("redis.call('PEXPIRE', KEYS[1], ARGV[4])");
        assertThat(lua).doesNotContain("ARGV[5]");
    }

    @Test
    void renewLuaRejectsMissingOrForeignReceipt() {
        String lua = RedisViewCounter.RENEW_LUA;

        assertThat(lua).contains("if not receipt or");
        assertThat(lua).contains("string.sub(receipt, 1, string.len(ARGV[1]) + 1) ~= ARGV[1] .. '|'");
        assertThat(lua).contains("return 0");
    }

    /**
     * 行为侧参数位：{@code renew} 必须传 2 个 Key + 4 个 ARGV。
     *
     * <p>多传或少传会让下面的 verify 匹配失败，因此该断言同时锁住「键个数」与「ARGV 个数」。
     */
    @Test
    @SuppressWarnings("unchecked")
    void renewCallsScriptWithTwoKeysAndFourArgv() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class))).thenReturn(1L);

        new RedisViewCounter(redis).renewPost("token-p", 7L);

        verify(redis).execute(any(RedisScript.class),
                eq(List.of(ViewKeys.postReceiptKey(7L), ViewKeys.postLeaseKey(7L))),
                eq("token-p"), anyString(), eq(Long.toString(ViewKeys.VIEW_LEASE.toMillis())),
                eq(Long.toString(ViewKeys.COUNT_TTL.toMillis())));
    }

    /** 行为侧参数位：{@code claim} 必须传 4 个 Key + 5 个 ARGV。 */
    @Test
    @SuppressWarnings("unchecked")
    void claimCallsScriptWithFourKeysAndFiveArgv() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        SetOperations<String, String> setOps = mock(SetOperations.class);
        when(redis.opsForSet()).thenReturn(setOps);
        when(setOps.members(ViewKeys.DIRTY_POSTS)).thenReturn(Set.of("7"));
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class)))
                .thenReturn("token-p|2");

        new RedisViewCounter(redis).claimPostCounts(1);

        verify(redis).execute(any(RedisScript.class),
                eq(List.of(ViewKeys.postCountKey(7L), ViewKeys.postReceiptKey(7L),
                        ViewKeys.postLeaseKey(7L), ViewKeys.DIRTY_POSTS)),
                anyString(), eq(Long.toString(ViewKeys.COUNT_TTL.toMillis())), eq("7"),
                anyString(), anyString());
    }

    private static Set<Integer> argvIndexes(String lua) {
        Set<Integer> indexes = new TreeSet<>();
        Matcher matcher = ARGV_INDEX.matcher(lua);
        while (matcher.find()) {
            indexes.add(Integer.parseInt(matcher.group(1)));
        }
        return indexes;
    }

    private static int countOf(String text, String needle) {
        int count = 0;
        int from = text.indexOf(needle);
        while (from >= 0) {
            count++;
            from = text.indexOf(needle, from + needle.length());
        }
        return count;
    }
}
