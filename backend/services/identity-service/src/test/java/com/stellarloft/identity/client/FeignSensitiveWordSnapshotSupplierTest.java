package com.stellarloft.identity.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.config.JacksonConfig;
import com.stellarloft.moderation.api.SensitiveWordEntry;
import com.stellarloft.moderation.api.SensitiveWordSnapshot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 快照 SPI 适配器的契约：只做透传，不做任何「聪明」的兜底。
 *
 * <p>重点守三件事：
 * <ol>
 *   <li><b>null 必须映射成 {@code Optional.empty()} 而不是空快照</b>。空快照
 *       （{@code changed=true, words=[]}）会被协调器当成「词库被清空」并<b>整体替换动态规则</b>——
 *       一次 200 但 body 为空的异常响应就能让注册与改资料的敏感词校验整体失效。</li>
 *   <li><b>本地版本号必须作为 {@code afterVersion} 发出去</b>。漏传或恒传 -1 时服务端每一轮
 *       都会扫全表并回全量词条，30s 对账从 O(1) 退化成 O(词表大小)。</li>
 *   <li><b>全局 Jackson 把 {@code Long} 序列化成字符串</b>（雪花 ID 超 JS 安全整数）。
 *       {@code SensitiveWordSnapshot#version} 是 {@code long}，必须能被
 *       {@code "12"} 这样的字符串反序列化回来——否则 Feign 侧静默拿到 0，
 *       而 0 恰好等于「无动态词库」，会让每次对账都误判成「服务端没变化」。</li>
 * </ol>
 */
class FeignSensitiveWordSnapshotSupplierTest {

    private GovernanceSensitiveWordFeignApi api;
    private FeignSensitiveWordSnapshotSupplier supplier;

    @BeforeEach
    void setUp() {
        api = mock(GovernanceSensitiveWordFeignApi.class);
        supplier = new FeignSensitiveWordSnapshotSupplier(api);
    }

    @Test
    void nullResponseYieldsEmptySoTheKernelIsLeftUntouched() {
        when(api.snapshot(0L)).thenReturn(null);

        assertThat(supplier.fetchIfUpdated(0L)).isEmpty();
    }

    @Test
    void nullDataYieldsEmptySoTheKernelIsLeftUntouched() {
        when(api.snapshot(7L)).thenReturn(ApiResponse.ok(null));

        assertThat(supplier.fetchIfUpdated(7L)).isEmpty();
    }

    @Test
    void changedSnapshotIsPassedThroughUnmodified() {
        SensitiveWordSnapshot snapshot = new SensitiveWordSnapshot(12L, null, true,
                List.of(new SensitiveWordEntry("违禁词", "CONTAINS"),
                        new SensitiveWordEntry("av", "WHOLE_WORD")));
        when(api.snapshot(11L)).thenReturn(ApiResponse.ok(snapshot));

        Optional<SensitiveWordSnapshot> fetched = supplier.fetchIfUpdated(11L);

        assertThat(fetched).contains(snapshot);
        assertThat(fetched.orElseThrow().version()).isEqualTo(12L);
        assertThat(fetched.orElseThrow().words()).hasSize(2);
    }

    @Test
    void localVersionIsForwardedAsAfterVersion() {
        when(api.snapshot(42L)).thenReturn(ApiResponse.ok(
                SensitiveWordSnapshot.unchanged(42L, null)));

        supplier.fetchIfUpdated(42L);

        // 传上去的是调用方的本地版本，不是恒定的 -1：服务端据此只读单行版本表就返回 changed=false
        verify(api).snapshot(42L);
    }

    @Test
    void longVersionSurvivesTheGlobalLongToStringJacksonCustomization() throws Exception {
        // 生产环境里快照是「治理服务序列化 → Feign 反序列化」走一趟的，
        // 而 JacksonConfig 把 Long/long 一律写成字符串。这条断言守住 version 不被写成 "12" 后读不回来。
        Jackson2ObjectMapperBuilder builder = new Jackson2ObjectMapperBuilder();
        new JacksonConfig().stellarJacksonCustomizer().customize(builder);
        ObjectMapper mapper = builder.build();

        SensitiveWordSnapshot original = new SensitiveWordSnapshot(12L, LocalDateTime.of(2026, 12, 1, 10, 0),
                true, List.of(new SensitiveWordEntry("违禁词", "CONTAINS")));
        String json = mapper.writeValueAsString(original);

        assertThat(json).contains("\"version\":\"12\"");
        SensitiveWordSnapshot restored = mapper.readValue(json, SensitiveWordSnapshot.class);
        assertThat(restored.version()).isEqualTo(12L);
        assertThat(restored.changed()).isTrue();
        assertThat(restored.words()).hasSize(1);
        assertThat(restored.words().get(0).normalizedWord()).isEqualTo("违禁词");
        assertThat(restored.words().get(0).matchMode()).isEqualTo("CONTAINS");
    }
}
