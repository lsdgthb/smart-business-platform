package com.smartbusiness.platform.dictionary;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.smartbusiness.platform.common.api.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

/**
 * Resolves dictionary values from the database on every call. New writes must use requireActive;
 * historic displays use resolveHistorical so that retired labels remain readable.
 */
@Component
public final class DictionaryResolver {

    private static final String UNAVAILABLE = "DICTIONARY_ITEM_UNAVAILABLE";
    private static final String ROOT_PARENT_CLAUSE = "parent_code IS NULL";
    private static final String MATCHING_PARENT_CLAUSE = "parent_code = ?";
    private static final RowMapper<DictionaryItem> ITEM_MAPPER = (resultSet, rowNum) -> new DictionaryItem(
            resultSet.getString("type_code"),
            resultSet.getString("code"),
            resultSet.getString("label_raw"),
            resultSet.getString("parent_code"),
            resultSet.getInt("effective_from_year"),
            resultSet.getObject("effective_to_year", Integer.class),
            resultSet.getBoolean("active"),
            resultSet.getInt("sort_order"),
            resultSet.getLong("version"));

    private final JdbcTemplate jdbcTemplate;

    public DictionaryResolver(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** Resolves a value only if its type and every ancestor are active and effective in year. */
    public DictionaryItem requireActive(String code, String type, int year) {
        DictionaryReference reference = new DictionaryReference(type, code, year);
        DictionaryItem item = find(reference.typeCode(), reference.code()).orElseThrow(this::unavailable);
        if (!isAvailable(item, reference.year(), new HashSet<>())) {
            throw unavailable();
        }
        return item;
    }

    /** Resolves a child only when it is an active child of the supplied active parent. */
    public DictionaryItem requireActiveChild(String code, String type, String parentCode, int year) {
        DictionaryReference.requireCode(parentCode, "parentCode");
        DictionaryItem child = requireActive(code, type, year);
        DictionaryItem parent = requireActive(parentCode, type, year);
        if (!parent.code().equals(child.parentCode())) {
            throw unavailable();
        }
        return child;
    }

    /**
     * Resolves a value previously stored by a business record. It intentionally ignores active and
     * effective-year lifecycle rules but never fabricates a label for a missing type/code pair.
     */
    public DictionaryItem resolveHistorical(String code, String type) {
        DictionaryReference.requireCode(type, "type");
        DictionaryReference.requireCode(code, "code");
        return find(type, code).orElseThrow(this::unavailable);
    }

    /** Rejects an unknown or retired dictionary type before an administrative item mutation. */
    public void requireActiveType(String type) {
        DictionaryReference.requireCode(type, "type");
        if (!isTypeActive(type)) {
            throw unavailable();
        }
    }

    /** Returns all item lifecycles for an authorized management view. */
    public List<DictionaryItem> allItems(String type) {
        DictionaryReference.requireCode(type, "type");
        return jdbcTemplate.query("""
                SELECT type_code, code, label_raw, parent_code, effective_from_year, effective_to_year,
                       active, sort_order, version
                FROM dict_item
                WHERE type_code = ?
                ORDER BY sort_order, code
                """, ITEM_MAPPER, type);
    }

    /** Returns only selectable values for a new record, ordered by server-controlled sort metadata. */
    public List<DictionaryItem> activeCandidates(String type, int year, String parentCode) {
        DictionaryReference.requireCode(type, "type");
        DictionaryReference.requireYear(year);
        if (parentCode != null) {
            DictionaryReference.requireCode(parentCode, "parentCode");
        }
        if (!isTypeActive(type)) {
            return List.of();
        }
        String parentClause = parentCode == null ? ROOT_PARENT_CLAUSE : MATCHING_PARENT_CLAUSE;
        Object[] parameters = parentCode == null
                ? new Object[] {type, year, year}
                : new Object[] {type, parentCode, year, year};
        String query = """
                SELECT type_code, code, label_raw, parent_code, effective_from_year, effective_to_year,
                       active, sort_order, version
                FROM dict_item
                WHERE type_code = ?
                  AND %s
                  AND active = TRUE
                  AND effective_from_year <= ?
                  AND (effective_to_year IS NULL OR effective_to_year >= ?)
                ORDER BY sort_order, code
                """.formatted(parentClause);
        List<DictionaryItem> candidates = jdbcTemplate.query(query, ITEM_MAPPER, parameters);
        return candidates.stream().filter(item -> isAvailable(item, year, new HashSet<>())).toList();
    }

    private boolean isAvailable(DictionaryItem item, int year, Set<String> visited) {
        if (!isTypeActive(item.typeCode()) || !item.active() || item.effectiveFromYear() > year
                || (item.effectiveToYear() != null && item.effectiveToYear() < year)
                || !visited.add(item.code())) {
            return false;
        }
        if (item.parentCode() == null) {
            return true;
        }
        return find(item.typeCode(), item.parentCode())
                .map(parent -> isAvailable(parent, year, visited))
                .orElse(false);
    }

    private Optional<DictionaryItem> find(String type, String code) {
        List<DictionaryItem> found = jdbcTemplate.query("""
                SELECT type_code, code, label_raw, parent_code, effective_from_year, effective_to_year,
                       active, sort_order, version
                FROM dict_item
                WHERE type_code = ? AND code = ?
                """, ITEM_MAPPER, type, code);
        return found.stream().findFirst();
    }

    private boolean isTypeActive(String type) {
        List<Boolean> active = jdbcTemplate.query("SELECT active FROM dict_type WHERE type_code = ?",
                (resultSet, rowNum) -> resultSet.getBoolean(1), type);
        return !active.isEmpty() && active.getFirst();
    }

    private BusinessException unavailable() {
        return new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, UNAVAILABLE);
    }
}
