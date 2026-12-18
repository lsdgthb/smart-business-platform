-- 合同履约整表覆盖 2025-2027 年度，但 V4 播种的合同字典项仅从 2026 年生效。
-- 字典候选人查询（activeCandidates）与保存校验（DictionaryResolver.requireActive）都按年度过滤，
-- 于是 2025 年度合同的枚举单元格下拉为空、选了也存不了。合同字典只服务合同履约模块，这里把
-- 生效起始年前移到最早的合同年度 2025，使各年度都能选中枚举值。
-- dict_item 的生效年受外键保护；新库在 V4 仅预置 2026，因此需先补齐 2025。
-- 已有年度可能已关账，冲突时不得改写其状态、版本或审计信息。
INSERT INTO fiscal_year (
    fiscal_year, status, version, created_at, created_by, updated_at, updated_by
)
VALUES (
    2025, 'OPEN', 0, UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM'
)
ON DUPLICATE KEY UPDATE fiscal_year = fiscal_year;

UPDATE dict_item
SET effective_from_year = 2025, version = version + 1, updated_at = UTC_TIMESTAMP(6), updated_by = 'SYSTEM'
WHERE type_code LIKE 'CONTRACT%'
  AND effective_from_year > 2025;

-- V4 播种时，「是否自动续签」「合同计提状态」在 PRD 初稿里标注为待确认，因此没有字典项。
-- 业务校对后确认：是否自动续签 = 是 / 否，合同计提状态 = 已计提 / 已支付。
INSERT INTO dict_item (
    type_code, code, label_raw, parent_code, effective_from_year, effective_to_year,
    active, sort_order, version, created_at, created_by, updated_at, updated_by
)
VALUES
    ('CONTRACT_AUTO_RENEW', 'YES', '是', NULL, 2025, NULL, TRUE, 10, 0, UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM'),
    ('CONTRACT_AUTO_RENEW', 'NO', '否', NULL, 2025, NULL, TRUE, 20, 0, UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM'),
    ('CONTRACT_ACCRUAL_STATUS', 'ACCRUED', '已计提', NULL, 2025, NULL, TRUE, 10, 0, UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM'),
    ('CONTRACT_ACCRUAL_STATUS', 'PAID', '已支付', NULL, 2025, NULL, TRUE, 20, 0, UTC_TIMESTAMP(6), 'SYSTEM', UTC_TIMESTAMP(6), 'SYSTEM');
