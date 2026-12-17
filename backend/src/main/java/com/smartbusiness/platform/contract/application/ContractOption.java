package com.smartbusiness.platform.contract.application;

import java.util.UUID;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;

/**
 * Minimal, immutable contract selector projection for later budget and allocation flows.
 * It carries no payment facts; those remain exclusively on ContractExecutionLine.
 */
public record ContractOption(UUID id, int year, String contractNumber, String name, boolean active,
                             @JsonSerialize(using = ToStringSerializer.class) long version) {
}
