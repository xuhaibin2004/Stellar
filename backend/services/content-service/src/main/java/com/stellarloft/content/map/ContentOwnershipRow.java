package com.stellarloft.content.map;

import lombok.Getter;
import lombok.Setter;

/**
 * 含软删行的归属行（申诉取证）。
 *
 * <p>只承载「作者 + 是否已删除」两个字段：申诉只需要证明目标归属，
 * 不得借这条 SQL 把已删除内容的标题、正文、状态带出来。
 */
@Getter
@Setter
public class ContentOwnershipRow {

    private Long authorId;

    private Boolean deleted;
}
