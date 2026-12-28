package com.project.wallet.controller.account;

import com.project.wallet.service.account.AccountService;
import com.project.wallet.service.account.AccountService.AccountView;
import com.project.wallet.service.account.AccountService.StatementPage;
import jakarta.validation.constraints.Pattern;
import java.net.URI;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/accounts")
@RequiredArgsConstructor
@Validated
public class AccountController {

    private final AccountService accounts;

    @PostMapping
    public ResponseEntity<AccountView> open(@AuthenticationPrincipal Jwt jwt) {
        AccountView created = accounts.openAccount(Long.parseLong(jwt.getSubject()));
        return ResponseEntity.created(URI.create("/api/v1/accounts/" + created.accountNumber()))
                .body(created);
    }

    @GetMapping("/{accountNumber}")
    public AccountView get(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable @Pattern(regexp = "[0-9]{12}") String accountNumber) {
        return accounts.getAccount(Long.parseLong(jwt.getSubject()), accountNumber);
    }

    @GetMapping("/{accountNumber}/entries")
    public StatementPage entries(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable @Pattern(regexp = "[0-9]{12}") String accountNumber,
            @RequestParam(required = false) Long before,
            @RequestParam(defaultValue = "20") int limit) {
        return accounts.getEntries(Long.parseLong(jwt.getSubject()), accountNumber, before, limit);
    }
}
