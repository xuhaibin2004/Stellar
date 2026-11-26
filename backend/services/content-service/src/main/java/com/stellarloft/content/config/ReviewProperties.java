package com.stellarloft.content.config;

import jakarta.annotation.PostConstruct;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * 先审后发策略配置（stellar.moderation.review，与敏感词同级）。
 *
 * <p>配置错误必须早暴露：{@code mode} 非法或阈值为负时构造器直接抛
 * {@link IllegalStateException} 让应用启动失败，不允许静默降级为「全部直接发布」。
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "stellar.moderation.review")
public class ReviewProperties {

    /** 模式常量：全部直接发布 / 仅新用户进审 / 全部进审 */
    public static final String MODE_OFF = "OFF";
    public static final String MODE_NEW_USER = "NEW_USER";
    public static final String MODE_ALL = "ALL";

    /** 总开关：false 时所有内容直接发布（默认，保证既有行为与历史测试不变） */
    private boolean enabled = false;

    /** OFF / NEW_USER / ALL */
    private String mode = MODE_NEW_USER;

    /** NEW_USER 模式：注册天数 < 该值视为新用户 */
    private int newUserDays = 7;

    /** NEW_USER 模式：已发布内容数（帖+问+答）< 该值视为新用户 */
    private int newUserContentCount = 3;

    /** 豁免角色（逗号分隔，Spring 自动绑定为 List） */
    private List<String> bypassRoles = List.of("MODERATOR", "ADMIN");

    /**
     * 绑定完成后校验（构造器时机拿不到绑定值：Spring 先无参构造再按 setter 绑定）。
     * 配置错误让应用启动失败，不能静默降级为「全部直接发布」。
     */
    @PostConstruct
    void validate() {
        if (!MODE_OFF.equals(mode) && !MODE_NEW_USER.equals(mode) && !MODE_ALL.equals(mode)) {
            throw new IllegalStateException(
                    "stellar.moderation.review.mode 只支持 OFF / NEW_USER / ALL，当前值: " + mode);
        }
        if (newUserDays < 0) {
            throw new IllegalStateException("stellar.moderation.review.new-user-days 不能为负数，当前值: " + newUserDays);
        }
        if (newUserContentCount < 0) {
            throw new IllegalStateException(
                    "stellar.moderation.review.new-user-content-count 不能为负数，当前值: " + newUserContentCount);
        }
    }
}