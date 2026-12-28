package com.project.wallet.common;

import com.project.wallet.dto.transfer.TransferDtos.TransferResponse;
import java.net.URI;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

public final class TransferResponseMapper {

    private TransferResponseMapper() {
    }

    public static ResponseEntity<Object> toResponse(TransferResponse result) {
        if ("FAILED".equals(result.status())) {
            ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                    HttpStatus.valueOf(422), "Transfer failed");
            problem.setProperty("code", result.failureCode());
            problem.setProperty("transferId", result.id());
            return ResponseEntity.status(422).body(problem);
        }
        return ResponseEntity.created(
                URI.create("/api/v1/transfers/" + result.id())).body(result);
    }
}