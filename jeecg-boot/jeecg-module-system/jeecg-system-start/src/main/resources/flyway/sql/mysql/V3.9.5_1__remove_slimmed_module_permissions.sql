-- Remove the retired navigation demo, component demo, Online low-code and gateway route menus.
-- Collect descendants explicitly so role/department/tenant relations are removed before menus.
DROP TEMPORARY TABLE IF EXISTS `_slim_permission_ids`;

CREATE TEMPORARY TABLE `_slim_permission_ids` (
  `id` varbinary(32) NOT NULL,
  PRIMARY KEY (`id`)
);

INSERT IGNORE INTO `_slim_permission_ids` (`id`)
VALUES
  ('1438108187455774722'),
  ('1438108196993622018'),
  ('1455100420297859074'),
  ('1439399179791409153');

INSERT IGNORE INTO `_slim_permission_ids` (`id`)
SELECT p1.id
FROM sys_permission p1
WHERE p1.parent_id IN ('1438108187455774722', '1438108196993622018', '1455100420297859074', '1439399179791409153')
UNION
SELECT p2.id
FROM sys_permission p1
JOIN sys_permission p2 ON p2.parent_id = p1.id
WHERE p1.parent_id IN ('1438108187455774722', '1438108196993622018', '1455100420297859074', '1439399179791409153')
UNION
SELECT p3.id
FROM sys_permission p1
JOIN sys_permission p2 ON p2.parent_id = p1.id
JOIN sys_permission p3 ON p3.parent_id = p2.id
WHERE p1.parent_id IN ('1438108187455774722', '1438108196993622018', '1455100420297859074', '1439399179791409153')
UNION
SELECT p4.id
FROM sys_permission p1
JOIN sys_permission p2 ON p2.parent_id = p1.id
JOIN sys_permission p3 ON p3.parent_id = p2.id
JOIN sys_permission p4 ON p4.parent_id = p3.id
WHERE p1.parent_id IN ('1438108187455774722', '1438108196993622018', '1455100420297859074', '1439399179791409153')
UNION
SELECT p5.id
FROM sys_permission p1
JOIN sys_permission p2 ON p2.parent_id = p1.id
JOIN sys_permission p3 ON p3.parent_id = p2.id
JOIN sys_permission p4 ON p4.parent_id = p3.id
JOIN sys_permission p5 ON p5.parent_id = p4.id
WHERE p1.parent_id IN ('1438108187455774722', '1438108196993622018', '1455100420297859074', '1439399179791409153')
UNION
SELECT p6.id
FROM sys_permission p1
JOIN sys_permission p2 ON p2.parent_id = p1.id
JOIN sys_permission p3 ON p3.parent_id = p2.id
JOIN sys_permission p4 ON p4.parent_id = p3.id
JOIN sys_permission p5 ON p5.parent_id = p4.id
JOIN sys_permission p6 ON p6.parent_id = p5.id
WHERE p1.parent_id IN ('1438108187455774722', '1438108196993622018', '1455100420297859074', '1439399179791409153');

DELETE FROM sys_depart_permission
WHERE BINARY permission_id IN (SELECT id FROM `_slim_permission_ids`);

DELETE FROM sys_depart_role_permission
WHERE BINARY permission_id IN (SELECT id FROM `_slim_permission_ids`);

DELETE FROM sys_permission_data_rule
WHERE BINARY permission_id IN (SELECT id FROM `_slim_permission_ids`);

DELETE FROM sys_role_permission
WHERE BINARY permission_id IN (SELECT id FROM `_slim_permission_ids`);

DELETE FROM sys_tenant_pack_perms
WHERE BINARY permission_id IN (SELECT id FROM `_slim_permission_ids`);

DELETE FROM sys_permission
WHERE BINARY id IN (SELECT id FROM `_slim_permission_ids`);

DROP TEMPORARY TABLE `_slim_permission_ids`;
