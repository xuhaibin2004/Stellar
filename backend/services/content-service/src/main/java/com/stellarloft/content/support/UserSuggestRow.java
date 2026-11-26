package com.stellarloft.content.support;

import lombok.Getter;
import lombok.Setter;

/** 用户联想行。 */
@Getter
@Setter
public class UserSuggestRow {
    private Long id;
    private String username;
    private String nickname;
    private String avatarUrl;
    private String role;
}