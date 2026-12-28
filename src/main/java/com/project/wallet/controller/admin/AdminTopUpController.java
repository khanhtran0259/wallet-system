package com.project.wallet.controller.admin;

import com.project.wallet.dto.transfer.TransferDtos.TopUpRequest;
import com.project.wallet.common.TransferResponseMapper;
import com.project.wallet.service.transfer.TransferService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** SecurityConfig restricts /api/v1/admin/** to ADMIN users. */
@RestController
@RequestMapping("/api/v1/admin/topups")
@RequiredArgsConstructor
public class AdminTopUpController {

    private final TransferService transfers;

    @PostMapping
    public ResponseEntity<Object> create(
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody TopUpRequest request) {
        return TransferResponseMapper.toResponse(
                transfers.topUp(Long.parseLong(jwt.getSubject()), idempotencyKey, request));
    }
}
