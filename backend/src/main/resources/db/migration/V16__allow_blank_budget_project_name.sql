-- 新增的预算项目行允许在未填写名称时先保存（与"空行可保存"的产品要求一致）。
ALTER TABLE budget_project DROP CHECK ck_budget_project_name_not_blank;
