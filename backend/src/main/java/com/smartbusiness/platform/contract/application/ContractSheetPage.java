package com.smartbusiness.platform.contract.application;

import java.util.List;

/** Cursor page whose items are always complete contract aggregates. */
public record ContractSheetPage(List<ContractSheetItem> items, Page page) {

    public ContractSheetPage {
        items = List.copyOf(items);
    }

    public record Page(int limit, boolean hasNext, String nextCursor) {
    }
}
