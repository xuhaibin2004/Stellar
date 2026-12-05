package com.stellarloft.mail.config;

import com.stellarloft.mail.client.IdentityMailUserFeignApi;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.Configuration;

/**
 * mail → identity Feign 客户端装配。
 *
 * <p>只登记用户目录这一个客户端：mail 没有其它跨服务调用，保持最小暴露面。
 */
@Configuration
@EnableFeignClients(clients = IdentityMailUserFeignApi.class)
public class IdentityFeignConfiguration {
}
