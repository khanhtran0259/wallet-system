package com.project.wallet.controller.admin;

import com.project.wallet.service.ledger.ReconciliationService;
import com.project.wallet.service.ledger.ReconciliationService.ReconciliationReport;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** SecurityConfig restricts /api/v1/admin/** to ADMIN users. */
@RestController
@RequestMapping("/api/v1/admin/reconciliation")
@RequiredArgsConstructor
public class AdminReconciliationController {

    private final ReconciliationService reconciliation;

    @GetMapping
    public ReconciliationReport report() {
        return reconciliation.reconcile();
    }
}
