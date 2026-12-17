package com.smartbusiness.platform.budget.api;

import java.util.UUID;

import com.smartbusiness.platform.contract.application.PaymentAllocationService;
import com.smartbusiness.platform.contract.application.PaymentAllocationSourcePage;
import com.smartbusiness.platform.contract.application.PaymentAllocationTargetView;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Read-only target-side allocation projection and authoritative source candidates. */
@RestController
@RequestMapping(path = "/api/v1/budget-years/{budgetYear}/contract-details/{detailId}",
        produces = MediaType.APPLICATION_JSON_VALUE)
public class PaymentAllocationTargetQueryController {

    private final PaymentAllocationService allocations;

    public PaymentAllocationTargetQueryController(PaymentAllocationService allocations) {
        this.allocations = allocations;
    }

    @GetMapping("/payment-allocations")
    public PaymentAllocationTargetView targetView(
            @PathVariable int budgetYear,
            @PathVariable UUID detailId) {
        return allocations.targetView(budgetYear, detailId);
    }

    @GetMapping("/allocation-sources")
    public PaymentAllocationSourcePage sourceOptions(
            @PathVariable int budgetYear,
            @PathVariable UUID detailId,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "50") int limit) {
        return allocations.sourceOptions(budgetYear, detailId, cursor, limit);
    }
}
