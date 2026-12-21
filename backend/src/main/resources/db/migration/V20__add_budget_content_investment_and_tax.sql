-- 预算新增项目内容/信息科技投入（项目级）与合同明细税额（含税-税额=不含税）。
ALTER TABLE budget_project
    ADD COLUMN project_content VARCHAR(2000) NULL AFTER project_name,
    ADD COLUMN tech_investment_type VARCHAR(128) NULL AFTER project_content;

ALTER TABLE budget_contract_detail
    ADD COLUMN tax_amount_cents BIGINT UNSIGNED NULL AFTER payment_amount_cents;
