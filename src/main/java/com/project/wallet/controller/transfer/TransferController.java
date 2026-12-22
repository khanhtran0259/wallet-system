package com.project.wallet.controller.transfer;

import com.project.wallet.dto.transfer.TransferDtos.TransferRequest;
import com.project.wallet.dto.transfer.TransferDtos.TransferResponse;
import com.project.wallet.service.transfer.TransferService;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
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
@RequestMapping("/api/v1/transfers")
@RequiredArgsConstructor
public class TransferController {

    private final TransferService transfers;

    @PostMapping
    public ResponseEntity<Object> create(
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody TransferRequest request) {
        TransferResponse result =
                transfers.transfer(Long.parseLong(jwt.getSubject()), idempotencyKey, request);
        if ("FAILED".equals(result.status())) {
            ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                    HttpStatus.valueOf(422), "Transfer failed");
            problem.setProperty("code", result.failureCode());
            problem.setProperty("transferId", result.id());
            return ResponseEntity.status(422).body(problem);
        }
        return ResponseEntity.created(URI.create("/api/v1/transfers/" + result.id())).body(result);
    }

    @GetMapping("/{id}")
    public TransferResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return transfers.get(Long.parseLong(jwt.getSubject()), id);
    }
}