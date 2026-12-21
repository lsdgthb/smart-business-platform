-- 合同履约新增领域分类/信息科技投入（文本下拉），以及计提税额（计提不含税 = 计提含税 − 计提税额）。
-- 六个分类字段（采购大类/小类、十四五、T-B-1(1)(2)(3)）仅在代码层下线，物理列保留为可空，历史值不丢。
ALTER TABLE contract
    ADD COLUMN it_domain_category VARCHAR(128) NULL AFTER name,
    ADD COLUMN tech_investment_type VARCHAR(128) NULL AFTER it_domain_category;

ALTER TABLE contract_execution_line
    ADD COLUMN accrual_tax_amount_cents BIGINT UNSIGNED NULL AFTER accrual_amount_cents;
