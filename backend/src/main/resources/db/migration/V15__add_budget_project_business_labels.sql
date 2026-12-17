ALTER TABLE budget_project
    ADD COLUMN business_group_name VARCHAR(160) NULL AFTER business_group_id,
    ADD COLUMN owner_name VARCHAR(160) NULL AFTER owner_id;
