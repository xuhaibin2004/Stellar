package com.stellarloft.content.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 标签治理配置（stellar.content.tag，标签治理轮次新增）。
 *
 * <p>只有自动建标签这一个开关：关闭后发帖 / 提问只能选「已存在且启用」的标签
 * （别名仍会自动归一到规范标签），适用于希望标签库完全由管理员维护的站点。
 * 默认 {@code true}，与引入本配置之前的行为完全一致。
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "stellar.content.tag")
public class TagProperties {

    /** 用户输入不存在的标签名时是否自动创建（默认 true，保持现状） */
    private boolean autoCreate = true;
}
