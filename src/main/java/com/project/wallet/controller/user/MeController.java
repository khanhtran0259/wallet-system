package com.project.wallet.controller.user;

import com.project.wallet.exception.ApiException;
import com.project.wallet.entity.user.User;
import com.project.wallet.repository.account.AccountRepository;
import com.project.wallet.repository.user.UserRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class MeController {

    public record AccountView(String accountNumber, String type, String currency, long balance, String status) {}

    public record MeResponse(
        long id,
        String phone,
        String email,
        String fullName,
        String role,
        boolean verified,
        List<AccountView> accounts) {}

    private final UserRepository users;
    private final AccountRepository accounts;

    @GetMapping("/me")
    public MeResponse me(@AuthenticationPrincipal Jwt jwt) {
        long userId = Long.parseLong(jwt.getSubject());
        User user = users.findById(userId)
            .filter(User::isActive)
            .orElseThrow(() -> ApiException.unauthorized("USER_NOT_FOUND", "Người dùng không tồn tại hoặc bị khóa"));
        List<AccountView> views = accounts.findByOwnerIdOrderByIdAsc(userId).stream()
            .map(a -> new AccountView(
                a.getAccountNumber(),
                a.getType().name(),
                a.getCurrency(),
                a.getBalance(),
                a.getStatus().name()))
            .toList();
        return new MeResponse(
            user.getId(),
            user.getPhone(),
            user.getEmail(),
            user.getFullName(),
            user.getRole().name(),
            user.isVerified(),
            views);
    }
}
