package com.smartbusiness.platform.dictionary;

/** Stable dictionary value with its original source label and lifecycle metadata. */
public record DictionaryItem(
        String typeCode,
        String code,
        String labelRaw,
        String parentCode,
        int effectiveFromYear,
        Integer effectiveToYear,
        boolean active,
        int sortOrder,
        long version) {
}
