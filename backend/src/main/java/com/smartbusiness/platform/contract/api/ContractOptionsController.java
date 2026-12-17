package com.smartbusiness.platform.contract.api;

import java.util.List;

import com.smartbusiness.platform.budget.application.BudgetApplicationService;
import com.smartbusiness.platform.contract.application.ContractApplicationService;
import com.smartbusiness.platform.contract.application.ContractOption;
import com.smartbusiness.platform.iam.authorization.AuthorizationGuard;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Scope-filtered active contract selector for the budget domain, not a general contract export. */
@RestController
@RequestMapping(path = "/api/v1/contract-years/{year}", produces = MediaType.APPLICATION_JSON_VALUE)
public class ContractOptionsController {

    private final ContractApplicationService contractApplicationService;
    private final AuthorizationGuard authorizationGuard;

    public ContractOptionsController(ContractApplicationService contractApplicationService, AuthorizationGuard authorizationGuard) {
        this.contractApplicationService = contractApplicationService;
        this.authorizationGuard = authorizationGuard;
    }

    @GetMapping("/options")
    public List<ContractOption> options(@PathVariable int year) {
        authorizationGuard.requirePermission(BudgetApplicationService.BUDGET_VIEW);
        return contractApplicationService.activeOptionsForBudget(year);
    }
}
