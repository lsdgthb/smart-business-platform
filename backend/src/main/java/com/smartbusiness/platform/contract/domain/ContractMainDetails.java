package com.smartbusiness.platform.contract.domain;

import java.util.UUID;

import com.smartbusiness.platform.common.money.MoneyCents;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

public record ContractMainDetails(
        @Size(max = 255) String vendorGroupName,
        @Size(max = 255) String projectOwnerName,
        @Size(max = 255) String handlerName,
        @Size(max = 255) String signatoryName,
        @Min(0) Integer originalCopyCount,
        MoneyCents exposureAmountCents,
        MoneyCents executedExposureAmountCents,
        UUID requestDepartmentId,
        UUID costDepartmentId,
        String remarks) {
}
