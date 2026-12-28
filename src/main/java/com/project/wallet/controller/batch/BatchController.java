package com.project.wallet.controller.batch;

import com.project.wallet.dto.batch.BatchDtos.BatchItemView;
import com.project.wallet.dto.batch.BatchDtos.BatchResponse;
import com.project.wallet.dto.batch.BatchDtos.CreateBatchRequest;
import com.project.wallet.service.batch.BatchService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/batches")
@RequiredArgsConstructor
public class BatchController {

    private final BatchService batches;

    @PostMapping
    public ResponseEntity<BatchResponse> create(
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody CreateBatchRequest request) {
        BatchResponse response = batches.create(Long.parseLong(jwt.getSubject()), idempotencyKey, request);
        return ResponseEntity.accepted().body(response);
    }

    @PostMapping("/{id}/approve")
    @PreAuthorize("hasRole('ADMIN')")
    public BatchResponse approve(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return batches.approve(Long.parseLong(jwt.getSubject()), id);
    }

    @PostMapping("/{id}/reject")
    @PreAuthorize("hasRole('ADMIN')")
    public BatchResponse reject(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return batches.reject(Long.parseLong(jwt.getSubject()), id);
    }

    @GetMapping("/{id}")
    public BatchResponse get(Authentication auth, @AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        boolean isAdmin = auth.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
        return batches.get(Long.parseLong(jwt.getSubject()), isAdmin, id);
    }

    @GetMapping("/{id}/items")
    public List<BatchItemView> items(
            Authentication auth,
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID id,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        boolean isAdmin = auth.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
        return batches.getItems(Long.parseLong(jwt.getSubject()), isAdmin, id, limit, offset);
    }
}
