package com.smartbusiness.platform.contract.application;

import java.util.List;
import java.util.UUID;

import com.smartbusiness.platform.common.api.BusinessException;
import com.smartbusiness.platform.contract.infrastructure.ContractDepartmentOptionMapper;
import com.smartbusiness.platform.iam.authorization.AuthorizationGuard;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Serves and validates the approved contract department catalogue. */
@Service
public class ContractDepartmentOptionService {

    private final ContractDepartmentOptionMapper mapper;
    private final AuthorizationGuard authorization;

    public ContractDepartmentOptionService(
            ContractDepartmentOptionMapper mapper,
            AuthorizationGuard authorization) {
        this.mapper = mapper;
        this.authorization = authorization;
    }

    @Transactional(readOnly = true)
    public List<ContractDepartmentOption> findActive() {
        authorization.requirePermission(ContractApplicationService.CONTRACT_VIEW);
        return mapper.findActive().stream()
                .map(row -> new ContractDepartmentOption(UUID.fromString(row.id()), row.label()))
                .toList();
    }

    public void requireActive(UUID id) {
        if (id != null && mapper.countActiveById(id.toString()) != 1) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "CONTRACT_DEPARTMENT_UNAVAILABLE");
        }
    }
}
