package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.dto.response.FinanceAccountBookResponse;
import com.homestay.pms_backend.dto.response.FinanceDashboardResponse;
import com.homestay.pms_backend.dto.response.FinanceJournalEntriesResponse;
import com.homestay.pms_backend.dto.response.FinanceProfitLossResponse;
import com.homestay.pms_backend.security.authorization.FinanceReportingAuthorizationGuard;
import com.homestay.pms_backend.service.FinanceReportingService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Objects;
import java.util.UUID;

/**
 * Read-only property-scoped finance reporting endpoints.
 */
@RestController
@RequestMapping("/api/v1/properties/{propertyId}/finance")
public class FinanceReportingController {

    private final FinanceReportingService financeReportingService;
    private final FinanceReportingAuthorizationGuard authorizationGuard;

    @Autowired
    public FinanceReportingController(
            FinanceReportingService financeReportingService,
            FinanceReportingAuthorizationGuard authorizationGuard
    ) {
        this.financeReportingService = Objects.requireNonNull(financeReportingService);
        this.authorizationGuard = Objects.requireNonNull(authorizationGuard);
    }

    @GetMapping("/dashboard")
    public ResponseEntity<FinanceDashboardResponse> getDashboard(
            @PathVariable UUID propertyId,
            @RequestParam(value = "preset", required = false) String preset,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestParam(value = "asOf", required = false) String asOf
    ) {
        authorizationGuard.requireFinanceReportRead(propertyId);
        return ResponseEntity.ok(financeReportingService.getDashboard(propertyId, preset, from, to, asOf));
    }

    @GetMapping("/profit-loss")
    public ResponseEntity<FinanceProfitLossResponse> getProfitLoss(
            @PathVariable UUID propertyId,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to
    ) {
        authorizationGuard.requireFinanceReportRead(propertyId);
        return ResponseEntity.ok(financeReportingService.getProfitLoss(propertyId, from, to));
    }

    @GetMapping("/journal-entries")
    public ResponseEntity<FinanceJournalEntriesResponse> getJournalEntries(
            @PathVariable UUID propertyId,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestParam(value = "accountCode", required = false) String accountCode,
            @RequestParam(value = "page", required = false) Integer page,
            @RequestParam(value = "size", required = false) Integer size
    ) {
        authorizationGuard.requireFinanceReportRead(propertyId);
        return ResponseEntity.ok(
                financeReportingService.getJournalEntries(propertyId, from, to, accountCode, page, size)
        );
    }

    @GetMapping("/cashbook")
    public ResponseEntity<FinanceAccountBookResponse> getCashbook(
            @PathVariable UUID propertyId,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestParam(value = "page", required = false) Integer page,
            @RequestParam(value = "size", required = false) Integer size
    ) {
        authorizationGuard.requireFinanceReportRead(propertyId);
        return ResponseEntity.ok(
                financeReportingService.getCashbook(propertyId, from, to, page, size)
        );
    }

    @GetMapping("/bankbook")
    public ResponseEntity<FinanceAccountBookResponse> getBankbook(
            @PathVariable UUID propertyId,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestParam(value = "page", required = false) Integer page,
            @RequestParam(value = "size", required = false) Integer size
    ) {
        authorizationGuard.requireFinanceReportRead(propertyId);
        return ResponseEntity.ok(
                financeReportingService.getBankbook(propertyId, from, to, page, size)
        );
    }
}
