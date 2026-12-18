package com.project.wallet.service.auth;

import com.project.wallet.utils.AccountNumbers;
import com.project.wallet.exception.ApiException;
import com.project.wallet.entity.account.Account;
import com.project.wallet.entity.user.User;
import com.project.wallet.repository.account.AccountRepository;
import com.project.wallet.repository.user.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Tạo người dùng và ví trong CÙNG một transaction: hoặc có cả hai, hoặc không có gì. */
@Service
@RequiredArgsConstructor
public class RegistrationService {

    public record Registered(long userId, String accountNumber) {}

    private static final int MAX_NUMBER_ATTEMPTS = 10;

    private final UserRepository users;
    private final AccountRepository accounts;

    @Transactional
    public Registered register(String phone, String email, String fullName, String passwordHash) {
        User savedUser;
        try {
            savedUser = users.saveAndFlush(new User(phone, email, fullName, passwordHash));
        } catch (DataIntegrityViolationException e) {
            String cause = String.valueOf(e.getMostSpecificCause().getMessage());
            if (cause.contains("users_phone_uq")) {
                throw ApiException.conflict("PHONE_TAKEN", "Số điện thoại đã được đăng ký");
            }
            if (cause.contains("users_email_uq")) {
                throw ApiException.conflict("EMAIL_TAKEN", "Email đã được đăng ký");
            }
            throw e;
        }

        for (int i = 0; i < MAX_NUMBER_ATTEMPTS; i++) {
            String number = AccountNumbers.next();
            if (!accounts.existsByAccountNumber(number)) {
                try {
                    accounts.saveAndFlush(Account.newWallet(savedUser.getId(), number));
                    return new Registered(savedUser.getId(), number);
                } catch (DataIntegrityViolationException ignored) {
                    // Retry if concurrent registration picked the same account number
                }
            }
        }
        throw new IllegalStateException("Không sinh được số tài khoản duy nhất");
    }
}
