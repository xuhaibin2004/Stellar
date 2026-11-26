package com.stellarloft.content.support;

import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** 用户搜索结果行（只含公开字段）。 */
@Getter
@Setter
public class UserSearchRow {
    private Long id;
    private String username;
    private String nickname;
    private String avatarUrl;
    private String role;
    private String bio;
    private LocalDateTime createdAt;
}