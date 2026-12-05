package com.stellarloft.mail.client;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.api.MailUserProfile;
import com.stellarloft.mail.map.MailUserView;
import feign.FeignException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * 用户目录客户端：mail 域唯一的「取收件人资料」入口，替代原先直查 {@code t_user} 的 Mapper。
 *
 * <p>故障语义严格区分两类，绝不允许混淆：
 * <ul>
 *   <li><b>用户不存在 / 已注销</b>（identity 返回 404 / 20004）→ {@link Optional#empty()}，
 *       调用方按 {@code SKIPPED(USER_NOT_FOUND)} / {@code SKIPPED(USER_DELETED)} 处理；</li>
 *   <li><b>identity 不可用</b>（连接失败、超时、5xx、空响应）→ 抛
 *       {@link MailUserDirectoryUnavailableException}，由 {@code EmailDispatcher} 的失败处理器
 *       走退避重试，<b>绝不</b>误判为「用户不存在」而静默丢信。</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class IdentityMailUserClient {

    private final IdentityMailUserFeignApi feignApi;

    public Optional<MailUserView> findById(Long userId) {
        if (userId == null || userId <= 0) {
            return Optional.empty();
        }
        ApiResponse<MailUserProfile> response;
        try {
            response = feignApi.mailProfile(userId);
        } catch (FeignException.NotFound e) {
            // 已注销 / 不存在：业务上的「查无此人」，不是故障
            return Optional.empty();
        } catch (FeignException e) {
            throw new MailUserDirectoryUnavailableException(userId, e);
        }
        if (response == null || response.data() == null) {
            // 200 但空载荷在契约上不可能出现；宁可重试也不能当成「用户不存在」
            throw new MailUserDirectoryUnavailableException(userId, null);
        }
        if (response.code() != ErrorCode.SUCCESS.getCode()) {
            throw new MailUserDirectoryUnavailableException(userId, null);
        }
        if (response.data().deleted()) {
            // 兜底：契约上已注销走 404，但投影 / 缓存 / 未来新增的查询路径可能返回 200 + deleted=true。
            // 绝不能给已注销账号继续发信——那是隐私事故，不只是投递失败。
            log.debug("用户已注销，按查无此人处理: userId={}", userId);
            return Optional.empty();
        }
        return Optional.of(toView(response.data()));
    }

    private static MailUserView toView(MailUserProfile profile) {
        MailUserView view = new MailUserView();
        view.setUsername(profile.username());
        view.setEmail(profile.email());
        view.setNickname(profile.nickname());
        return view;
    }
}
