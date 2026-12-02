package com.stellarloft.identity.domain.service;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.sensitive.SensitiveWordMatcher;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 身份域文本防线：注册用户名、个人资料（昵称 / 简介 / 技术栈标签）、第三方登录兜底清洗。
 *
 * <p><b>与 {@code content} / {@code notification} 的同名类保持逐字一致</b>的只有
 * {@link #REJECT_MESSAGE} 与 {@code 400/10001} 这一层契约——用户在全站任何入口提交含敏感词的文本，
 * 看到的都应该是同一句话，否则「改昵称被拒」和「发帖被拒」会给出不同提示，
 * 反而提示了「哪条路径查了词库」。
 *
 * <p><b>比另外两个服务多一个 {@link #contains(String...)}</b>：OAuth 首次建号不能拒收
 * （GitHub 主页简介命中某个词就让人永远无法用第三方登录，是比放过一个词严重得多的事故），
 * 所以那里需要「问一句命不命中」而不是「命中就抛」。两个方法共用同一个内核实例，
 * 判定结果必然一致。
 *
 * <p><b>{@code identity-enabled} 灰度开关</b>：默认 {@code true}。关闭后 {@link #assertClean}
 * 空转、{@link #contains} 恒 {@code false}——即身份域整体退出词库拦截。这是一个
 * <b>安全降级</b>而非功能开关，因此关闭时会在构造期打一条 WARN：静默失效比配置错误更难排查。
 */
@Slf4j
@Component
public class SensitiveContentGuard {

    /** 命中时的统一文案（不泄漏命中了哪个词，与 content / notification 逐字一致） */
    public static final String REJECT_MESSAGE = "内容包含敏感词，请修改后重试";

    private final SensitiveWordMatcher matcher;

    /** 身份域灰度开关：false 时本类整体空转（见类注释） */
    private final boolean enabled;

    public SensitiveContentGuard(
            SensitiveWordMatcher matcher,
            @Value("${stellar.moderation.sensitive-lexicon.identity-enabled:true}") boolean enabled) {
        this.matcher = matcher;
        this.enabled = enabled;
        if (!enabled) {
            log.warn("身份域敏感词拦截已被显式关闭（stellar.moderation.sensitive-lexicon.identity-enabled=false）："
                    + "注册用户名 / 昵称 / 简介 / 技术栈 / OAuth 资料将不再做敏感词校验");
        }
    }

    /**
     * 校验若干文本字段，任一命中即拒绝。
     *
     * @throws BizException 400/10001，文案固定为 {@link #REJECT_MESSAGE}
     */
    public void assertClean(String... texts) {
        if (!enabled) {
            return;
        }
        if (matcher.contains(texts)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, REJECT_MESSAGE);
        }
    }

    /**
     * 是否存在敏感词（不抛异常）。
     *
     * <p>供「不能拒收、只能清洗」的场景使用（目前是 {@code OAuthAccountProvisioner}）。
     * 开关关闭时恒 {@code false}，与 {@link #assertClean} 保持一致。
     */
    public boolean contains(String... texts) {
        return enabled && matcher.contains(texts);
    }

    /** 身份域拦截是否生效（观测/测试用） */
    public boolean isEnabled() {
        return enabled;
    }
}
