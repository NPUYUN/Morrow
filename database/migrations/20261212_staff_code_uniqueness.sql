SET NAMES utf8mb4;
USE mall4cloud_multishop;
ALTER TABLE shop_user ADD UNIQUE KEY uq_shop_staff_code(shop_id,code);
USE mall4cloud_platform;
ALTER TABLE sys_user ADD UNIQUE KEY uq_platform_staff_code(code);
