package com.stellarloft.mail.config;

import com.stellarloft.mail.domain.service.MailTransport;
import com.stellarloft.mail.gateway.impl.SmtpMailTransport;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mail.javamail.JavaMailSenderImpl;

/**
 * SMTP 模式的装配与启动校验。
 *
 * <p>为什么不用「构造器 + @Value 校验 + SmtpMailTransport 上的 @Component」：
 * 两个 Bean 的实例化顺序不受控，而 {@code MailSenderAutoConfiguration} 只在
 * spring.mail.host 这个键**存在**时才创建 {@code JavaMailSender}（不判非空）。
 * 一旦有人删掉 yml 里那一行，@Component 的字段注入会先抛 NoSuchBeanDefinitionException，
 * 把可读的「请配置 spring.mail.host」淹掉。
 * 这里把校验放在 @Bean 工厂方法体内，并用 ObjectProvider 把 JavaMailSender 的解析
 * 推迟到校验之后 —— 无论顺序如何，看到的都是这条明确报错。
 */
@Configuration
@ConditionalOnProperty(name = "stellar.mail.transport", havingValue = "SMTP")
public class SmtpMailConfig {

    @Bean
    MailTransport smtpMailTransport(MailProperties properties,
                                    @Value("${spring.mail.host:}") String host,
                                    ObjectProvider<JavaMailSenderImpl> senders) {
        if (host == null || host.isBlank()) {
            throw new IllegalStateException(
                    "SMTP 模式必须配置 spring.mail.host（当前为空）；"
                            + "本地开发请改用 stellar.mail.transport=FILE");
        }
        JavaMailSenderImpl sender = senders.getIfAvailable();
        if (sender == null) {
            throw new IllegalStateException(
                    "未检测到 JavaMailSender：请确认已引入 spring-boot-starter-mail");
        }
        return new SmtpMailTransport(sender, properties);
    }
}