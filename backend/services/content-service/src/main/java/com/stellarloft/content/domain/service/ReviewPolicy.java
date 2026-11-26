package com.stellarloft.content.domain.service;

import com.stellarloft.identity.api.AuthorSnapshot;
import org.springframework.stereotype.Component;

import java.util.List;
import com.stellarloft.content.config.ReviewProperties;

/**
 * 先审后发判定（纯函数 + 薄封装）。
 *
 * <p>放置位置说明：判定只被 content / qa 的创建路径调用，属内容域策略，故与
 * {@link ReviewProperties} 同置 {@code content.review}；作者快照是 identity 的契约
 * （{@link AuthorSnapshot}），content → identity 只走 api 包，不产生实现依赖。
 *
 * <p>判定逻辑抽成 {@code public static} 纯函数便于单测；实例方法读取
 * {@link ReviewProperties} 供 Service 注入调用。
 */
@Component
public class ReviewPolicy {

    private final ReviewProperties properties;

    public ReviewPolicy(ReviewProperties properties) {
        this.properties = properties;
    }

    /** 按当前配置判定该作者是否需要先审后发 */
    public boolean requiresReview(AuthorSnapshot author) {
        return requiresReview(properties.isEnabled(), properties.getMode(),
                properties.getNewUserDays(), properties.getNewUserContentCount(),
                properties.getBypassRoles(), author);
    }

    public String mode() {
        return properties.getMode();
    }

    /**
     * 纯函数：返回 true 表示需要先审后发。
     * 判定顺序严格短路：开关/模式 → 豁免角色 → ALL → NEW_USER 阈值。
     */
    public static boolean requiresReview(boolean enabled, String mode, int newUserDays,
                                         int newUserContentCount, List<String> bypassRoles,
                                         AuthorSnapshot author) {
        if (!enabled || ReviewProperties.MODE_OFF.equals(mode)) {
            return false;
        }
        if (author.role() != null && bypassRoles != null
                && bypassRoles.stream().anyMatch(role -> role.equalsIgnoreCase(author.role()))) {
            return false;
        }
        if (ReviewProperties.MODE_ALL.equals(mode)) {
            return true;
        }
        if (ReviewProperties.MODE_NEW_USER.equals(mode)) {
            return author.accountAgeDays() < newUserDays
                    || author.publishedContentCount() < newUserContentCount;
        }
        return false;
    }
}
