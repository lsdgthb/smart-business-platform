package com.smartbusiness.platform.budget.application;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.smartbusiness.platform.contract.infrastructure.ContractDisplayQueryParameters;
import com.smartbusiness.platform.contract.infrastructure.ContractMapper;
import com.smartbusiness.platform.iam.authorization.DataScopeContext;
import org.springframework.stereotype.Service;

/** Resolves only scope-visible display facts while retaining opaque identities for existing links. */
@Service
public final class BudgetContractDisplayResolver {

    public static final String AVAILABLE = "AVAILABLE";
    public static final String LINKED_BUT_UNAVAILABLE = "LINKED_BUT_UNAVAILABLE";
    private static final int QUERY_CHUNK_SIZE = 500;

    private final ContractMapper contractMapper;

    public BudgetContractDisplayResolver(ContractMapper contractMapper) {
        this.contractMapper = contractMapper;
    }

    public Map<ContractKey, ContractDisplay> resolve(Set<ContractKey> requestedKeys, DataScopeContext scope) {
        List<ContractKey> keys = requestedKeys.stream()
                .sorted(Comparator.comparingInt(ContractKey::fiscalYear)
                        .thenComparing(key -> key.contractId().toString()))
                .toList();
        Map<ContractKey, ContractDisplay> resolved = new LinkedHashMap<>();
        keys.forEach(key -> resolved.put(key, ContractDisplay.unavailable()));
        for (int from = 0; from < keys.size(); from += QUERY_CHUNK_SIZE) {
            List<ContractKey> chunk = keys.subList(from, Math.min(from + QUERY_CHUNK_SIZE, keys.size()));
            List<ContractDisplayQueryParameters.ContractKey> queryKeys = new ArrayList<>(chunk.size());
            for (ContractKey key : chunk) {
                queryKeys.add(new ContractDisplayQueryParameters.ContractKey(
                        key.fiscalYear(), key.contractId().toString()));
            }
            for (Map<String, Object> row : contractMapper.selectVisibleBudgetContractDisplays(
                    ContractDisplayQueryParameters.of(queryKeys, scope))) {
                ContractKey key = new ContractKey(((Number) row.get("fiscal_year")).intValue(),
                        UUID.fromString((String) row.get("id")));
                resolved.put(key, new ContractDisplay(AVAILABLE,
                        (String) row.get("contract_number_raw"), (String) row.get("name")));
            }
        }
        return Map.copyOf(resolved);
    }

    public record ContractKey(int fiscalYear, UUID contractId) {
    }

    public record ContractDisplay(String status, String contractNumber, String contractName) {

        static ContractDisplay unavailable() {
            return new ContractDisplay(LINKED_BUT_UNAVAILABLE, null, null);
        }
    }
}
