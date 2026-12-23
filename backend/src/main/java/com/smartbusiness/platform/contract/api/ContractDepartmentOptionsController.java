package com.smartbusiness.platform.contract.api;

import java.util.List;

import com.smartbusiness.platform.contract.application.ContractDepartmentOption;
import com.smartbusiness.platform.contract.application.ContractDepartmentOptionService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/api/v1/contracts/department-options", produces = MediaType.APPLICATION_JSON_VALUE)
public class ContractDepartmentOptionsController {

    private final ContractDepartmentOptionService options;

    public ContractDepartmentOptionsController(ContractDepartmentOptionService options) {
        this.options = options;
    }

    @GetMapping
    public List<ContractDepartmentOption> list() {
        return options.findActive();
    }
}
