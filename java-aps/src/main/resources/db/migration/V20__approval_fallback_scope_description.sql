-- 明确审批代办的“无专人”口径：必须按当前版本 / 签收产线的数据范围判断，
-- 且禁止自审时不能把提交人计为可处理该节点的专人。
UPDATE system_setting
SET description = '仅当当前版本全部产线（签收为指定产线）没有有效专用权限持有人时，是否允许具有发布权的账号代办；禁止自审时排除提交人'
WHERE setting_key = 'approval.admin_fallback';
