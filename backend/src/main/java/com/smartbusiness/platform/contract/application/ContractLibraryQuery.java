package com.smartbusiness.platform.contract.application;

import com.smartbusiness.platform.contract.application.ContractSheetQuery.ContractSort;
import com.smartbusiness.platform.contract.domain.ContractNumber;
import com.smartbusiness.platform.dictionary.DictionaryReference;

public record ContractLibraryQuery(Integer year, String search, ContractSheetQuery sheetQuery) {

    private static final ContractSort DEFAULT_SORT = new ContractSort(ContractSort.Field.GROUP_SERIAL, ContractSort.Direction.DESC);

    public ContractLibraryQuery {
        if (year != null) DictionaryReference.requireYear(year);
        if (search != null) {
            if (search.length() > 255) throw new IllegalArgumentException("Contract search exceeds 255 characters");
            search = search.isBlank() ? null : search.strip();
        }
    }

    ContractSort effectiveSort() {
        return sheetQuery.sort().isEmpty() ? DEFAULT_SORT : sheetQuery.sort().getFirst();
    }

    String normalizedNumberSearch() {
        if (search == null) return null;
        try {
            return ContractNumber.normalize(search);
        } catch (IllegalArgumentException exception) {
            // Normalization can expand the input beyond the maximum stored contract number length.
            return null;
        }
    }
}
