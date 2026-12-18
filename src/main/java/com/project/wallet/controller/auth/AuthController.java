package com.project.wallet.controller.auth;

import com.project.wallet.dto.auth.AuthDtos.LoginRequest;
import com.project.wallet.dto.auth.AuthDtos.PhoneRequest;
import com.project.wallet.dto.auth.AuthDtos.RefreshRequest;
import com.project.wallet.dto.auth.AuthDtos.RegisterRequest;
import com.project.wallet.dto.auth.AuthDtos.RegisterResponse;
import com.project.wallet.dto.auth.AuthDtos.TokenResponse;
import com.project.wallet.dto.auth.AuthDtos.VerifyOtpRequest;
import com.project.wallet.service.auth.AuthService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService auth;

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public RegisterResponse register(@Valid @RequestBody RegisterRequest request) {
        return auth.register(request);
    }

    @PostMapping("/verify-otp")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void verifyOtp(@Valid @RequestBody VerifyOtpRequest request) {
        auth.verifyOtp(request);
    }

    @PostMapping("/resend-otp")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void resendOtp(@Valid @RequestBody PhoneRequest request) {
        auth.resendOtp(request.phone());
    }

    @PostMapping("/login")
    public TokenResponse login(@Valid @RequestBody LoginRequest request) {
        return auth.login(request);
    }

    @PostMapping("/refresh")
    public TokenResponse refresh(@Valid @RequestBody RefreshRequest request) {
        return auth.refresh(request.refreshToken());
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(@Valid @RequestBody RefreshRequest request) {
        auth.logout(request.refreshToken());
    }
}
