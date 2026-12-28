package com.project.wallet.controller.bank;

import com.project.wallet.dto.bank.ExternalTransferDtos.ExternalTransferRequest;
import com.project.wallet.dto.bank.ExternalTransferDtos.ExternalTransferResponse;
import com.project.wallet.service.bank.ExternalTransferService;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/external-transfers")
@RequiredArgsConstructor
public class ExternalTransferController {

    private final ExternalTransferService externalTransfers;

    @PostMapping
    public ResponseEntity<ExternalTransferResponse> create(
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody ExternalTransferRequest request) {
        ExternalTransferResponse response =
                externalTransfers.submit(Long.parseLong(jwt.getSubject()), idempotencyKey, request);
        return ResponseEntity.accepted().body(response);
    }

    @GetMapping("/{id}")
    public ExternalTransferResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return externalTransfers.get(Long.parseLong(jwt.getSubject()), id);
    }
}
