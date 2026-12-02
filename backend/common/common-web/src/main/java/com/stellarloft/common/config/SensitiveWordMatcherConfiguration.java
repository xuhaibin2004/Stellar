package com.stellarloft.common.config;

import com.stellarloft.common.sensitive.SensitiveWordMatcher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 敏感词内核的 Spring 装配：把配置项 {@code stellar.moderation.sensitive-words}
 * （逗号分隔，环境变量 STELLAR_SENSITIVE_WORDS）绑定成 {@link SensitiveWordMatcher} Bean。
 *
 * <p>内核本身在 common-core（纯算法、零框架依赖），本类只负责“配置 → Bean”。
 * 与其他 common-web 配置类同处 {@code com.stellarloft.common.config}，由各服务启动类的
 * {@code scanBasePackages} 包含 {@code com.stellarloft.common} 时生效；
 * 服务若已有同类型 Bean，本装配自动让位（{@code @ConditionalOnMissingBean}）。
 *
 * <p><b>本类只负责「静态基线」这一层</b>：把环境变量解析成词条。动态词库的拉取、合并与热替换
 * 由 {@code com.stellarloft.common.lexicon.SensitiveLexiconConfiguration} 装配
 * （协调器 + 发布器 + 弹性订阅管理器），两层的契约是同一个 {@link SensitiveWordMatcher} 实例——
 * 动态引擎拿到内核后调用 {@code updateDynamicRules} 整体替换动态规则，静态基线始终保持不动。
 * 因此<b>本类的生产代码不需要为动态词库做任何改动</b>：没有服务注册快照拉取实现时，
 * 行为与动态词库上线前逐字节一致。
 */
@Configuration(proxyBeanMethods = false)
public class SensitiveWordMatcherConfiguration {

    private static final Logger log = LoggerFactory.getLogger(SensitiveWordMatcherConfiguration.class);

    @Bean
    @ConditionalOnMissingBean
    public SensitiveWordMatcher sensitiveWordMatcher(
            @Value("${stellar.moderation.sensitive-words:}") String configured) {
        SensitiveWordMatcher matcher = new SensitiveWordMatcher(configured);
        if (matcher.wordCount() > 0) {
            // 只打印数量，绝不打印词本身
            log.info("敏感词过滤已启用: wordCount={}", matcher.wordCount());
        }
        return matcher;
    }
}
