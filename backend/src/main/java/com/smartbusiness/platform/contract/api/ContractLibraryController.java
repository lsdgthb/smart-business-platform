package com.smartbusiness.platform.contract.api;

import com.smartbusiness.platform.contract.application.ContractLibraryService;
import com.smartbusiness.platform.contract.application.ContractOptionPage;
import com.smartbusiness.platform.contract.application.ContractSheetPage;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/api/v1/contracts", produces = MediaType.APPLICATION_JSON_VALUE)
public class ContractLibraryController {

    private final ContractLibraryService contracts;

    public ContractLibraryController(ContractLibraryService contracts) {
        this.contracts = contracts;
    }

    @PostMapping(path = "/sheet/query", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ContractSheetPage query(@RequestBody ContractLibraryQueryRequest request) {
        return contracts.query(request.toQuery());
    }

    @GetMapping("/options")
    public ContractOptionPage options(
            @RequestParam(required = false) Integer year,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit) {
        return contracts.options(new ContractLibraryQueryRequest(year, search, cursor, limit, null, null).toQuery());
    }
}
