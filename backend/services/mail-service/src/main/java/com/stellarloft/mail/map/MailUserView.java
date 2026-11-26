package com.stellarloft.mail.map;

import lombok.Data;
import org.springframework.util.StringUtils;

/**
 * 邮件服务对 {@code t_user} 的只读投影：仅含发信 / 脱敏所需的最小字段集合。
 */
@Data
public class MailUserView {

    private String username;
    private String email;
    private String nickname;

    /** 收件人称呼回退：nickname -> username -> "同学" */
    public String displayNickname() {
        if (StringUtils.hasText(nickname)) {
            return nickname;
        }
        if (StringUtils.hasText(username)) {
            return username;
        }
        return "同学";
    }
}