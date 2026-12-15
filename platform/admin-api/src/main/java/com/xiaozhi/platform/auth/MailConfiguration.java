package com.xiaozhi.platform.auth;

import com.xiaozhi.platform.ApiException;
import java.util.Arrays;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;

@Configuration
class MailConfiguration {
    @Bean
    CodeDelivery delivery(Environment environment, @Value("${MAIL_MODE:smtp}") String mode,
            @Value("${SMTP_HOST:}") String host, @Value("${SMTP_PORT:465}") int port,
            @Value("${SMTP_USERNAME:}") String username, @Value("${SMTP_PASSWORD:}") String password,
            @Value("${SMTP_FROM:}") String from, @Value("${SMTP_SSL:true}") boolean ssl) {
        if ("log".equals(mode) && Arrays.equals(environment.getActiveProfiles(), new String[]{"dev"})) {
            return (email, code) -> LoggerFactory.getLogger(CodeDelivery.class).info("DEV login code: {}", code);
        }
        if (!"smtp".equals(mode)) throw new IllegalArgumentException("MAIL_MODE must be smtp outside dev");
        var mail = new JavaMailSenderImpl();
        mail.setHost(host);
        mail.setPort(port);
        mail.setUsername(username);
        mail.setPassword(password);
        var props = mail.getJavaMailProperties();
        props.setProperty("mail.smtp.auth", Boolean.toString(!username.isBlank()));
        props.setProperty("mail.smtp.ssl.enable", Boolean.toString(ssl));
        props.setProperty("mail.smtp.ssl.checkserveridentity", "true");
        props.setProperty("mail.smtp.starttls.required", Boolean.toString(!ssl));
        for (String name : new String[]{"connectiontimeout", "timeout", "writetimeout"}) {
            props.setProperty("mail.smtp." + name, "5000");
        }
        return (email, code) -> {
            if (host.isBlank() || from.isBlank()) {
                throw new ApiException(503, "SMTP_NOT_CONFIGURED", "尚未配置邮箱服务");
            }
            var message = new SimpleMailMessage();
            message.setFrom(from);
            message.setTo(email);
            message.setSubject("小智登录验证码");
            message.setText("验证码为 " + code + "，10 分钟内有效。请勿转发。");
            try {
                mail.send(message);
            } catch (MailException ex) {
                throw new ApiException(502, "SMTP_FAILED", "验证码发送失败");
            }
        };
    }
}
