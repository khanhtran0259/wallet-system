package com.project.wallet.service.auth;

import com.project.wallet.utils.Masking;
import com.project.wallet.config.AppProperties;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

/** Gửi OTP qua email (giả lập thay SMS). */
@Slf4j
@Service
@RequiredArgsConstructor
public class MailService {

    private final JavaMailSender sender;
    private final AppProperties props;

    /** Lỗi gửi mail chỉ được ghi log, người dùng có thể xin gửi lại. Không ghi mã OTP vào log. */
    @Async
    public void sendOtp(String to, String code, Duration ttl) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(props.mail().from());
        message.setTo(to);
        message.setSubject("Mã xác minh ví điện tử");
        message.setText("Mã xác minh của bạn là: " + code + "\n"
            + "Mã có hiệu lực trong " + ttl.toMinutes() + " phút. Không chia sẻ mã này với bất kỳ ai.");
        try {
            sender.send(message);
        } catch (MailException e) {
            log.warn("Không gửi được email OTP tới {}: {}", Masking.email(to), e.getMessage());
        }
    }
}
