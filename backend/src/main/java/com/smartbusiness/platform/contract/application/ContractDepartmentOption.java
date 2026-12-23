package com.smartbusiness.platform.contract.application;

import java.util.UUID;

/** Fixed business catalogue entry used by both contract department columns. */
public record ContractDepartmentOption(UUID id, String label) {
}
