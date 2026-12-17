package com.smartbusiness.platform.contract.application;

import java.util.List;

public record ContractOptionPage(List<ContractOption> items, ContractSheetPage.Page page) {

    public ContractOptionPage {
        items = List.copyOf(items);
    }
}
