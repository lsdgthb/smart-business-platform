package com.smartbusiness.platform.contract.api;

import java.util.UUID;

import com.smartbusiness.platform.contract.application.PaymentAllocationService;
import com.smartbusiness.platform.contract.application.PaymentAllocationSourceView;
import com.smartbusiness.platform.contract.application.PaymentAllocationTargetPage;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Read-only, bidirectional payment-allocation HTTP boundary. */
@RestController
@RequestMapping(path = "/api/v1/contract-years/{contractYear}/execution-lines/{executionLineId}",
        produces = MediaType.APPLICATION_JSON_VALUE)
public class PaymentAllocationQueryController {

    private final PaymentAllocationService allocations;

    public PaymentAllocationQueryController(PaymentAllocationService allocations) {
        this.allocations = allocations;
    }

    @GetMapping("/payment-allocations")
    public PaymentAllocationSourceView sourceView(
            @PathVariable int contractYear,
            @PathVariable UUID executionLineId) {
        return allocations.sourceView(contractYear, executionLineId);
    }

    @GetMapping("/allocation-targets")
    public PaymentAllocationTargetPage targetOptions(
            @PathVariable int contractYear,
            @PathVariable UUID executionLineId,
            @RequestParam(required = false) String query,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "50") int limit) {
        return allocations.targetOptions(contractYear, executionLineId, query, cursor, limit);
    }
}
