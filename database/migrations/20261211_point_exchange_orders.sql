SET NAMES utf8mb4;
USE mall4cloud_product;
CREATE TABLE morrow_exchange_product (
 exchange_product_id BIGINT NOT NULL,sku_id BIGINT NOT NULL,points_required BIGINT NOT NULL,exchange_stock INT NOT NULL,
 reserved_stock INT NOT NULL DEFAULT 0,sold_stock INT NOT NULL DEFAULT 0,per_user_limit INT NOT NULL,status TINYINT NOT NULL,
 deleted TINYINT NOT NULL DEFAULT 0,version INT NOT NULL DEFAULT 1,PRIMARY KEY(exchange_product_id),UNIQUE KEY uk_exchange_sku(sku_id),
 CONSTRAINT chk_exchange_capacity CHECK(exchange_stock>=reserved_stock+sold_stock AND reserved_stock>=0 AND sold_stock>=0),
 CONSTRAINT chk_exchange_points CHECK(points_required>0 AND points_required<=2147483647)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE morrow_exchange_user_quota (
 exchange_product_id BIGINT NOT NULL,user_id BIGINT NOT NULL,reserved_quantity INT NOT NULL DEFAULT 0,purchased_quantity INT NOT NULL DEFAULT 0,
 PRIMARY KEY(exchange_product_id,user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE morrow_exchange_reservation (
 order_item_id BIGINT NOT NULL,user_id BIGINT NOT NULL,exchange_product_id BIGINT NOT NULL,payment_group_id VARCHAR(100) NOT NULL,
 quantity INT NOT NULL,points_required BIGINT NOT NULL,status VARCHAR(16) NOT NULL,PRIMARY KEY(order_item_id),
 UNIQUE KEY uk_exchange_group(payment_group_id),KEY idx_exchange_reserved(exchange_product_id,status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE morrow_exchange_audit (
 audit_id BIGINT NOT NULL AUTO_INCREMENT,exchange_product_id BIGINT NOT NULL,actor_id BIGINT NOT NULL,action VARCHAR(16) NOT NULL,
 details_json JSON NOT NULL,created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),PRIMARY KEY(audit_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE morrow_exchange_reservation_event (
 event_key VARCHAR(120) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,order_item_id BIGINT NOT NULL,user_id BIGINT NOT NULL,
 exchange_product_id BIGINT NOT NULL,quantity INT NOT NULL,type VARCHAR(16) NOT NULL,created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),PRIMARY KEY(event_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
USE mall4cloud_order;
ALTER TABLE `order` ADD COLUMN order_type VARCHAR(24) NOT NULL DEFAULT 'PURCHASE';
CREATE TABLE morrow_exchange_order (
 exchange_order_id BIGINT NOT NULL,order_id BIGINT NOT NULL,user_id BIGINT NOT NULL,order_item_id BIGINT NOT NULL,exchange_product_id BIGINT NOT NULL,
 payment_group_id VARCHAR(100) NOT NULL,quantity INT NOT NULL,points_required BIGINT NOT NULL,points_used BIGINT NOT NULL,product_snapshot_json JSON NOT NULL,
 created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),PRIMARY KEY(exchange_order_id),UNIQUE KEY uk_exchange_native_order(order_id),
 UNIQUE KEY uk_exchange_native_item(order_item_id),UNIQUE KEY uk_exchange_payment_group(payment_group_id),KEY idx_exchange_user(user_id,exchange_order_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE morrow_exchange_order_operation (
 user_id BIGINT NOT NULL,business_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,action VARCHAR(16) NOT NULL,
 request_digest CHAR(64) NOT NULL,exchange_order_id BIGINT NOT NULL,response_json JSON NOT NULL,created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
 PRIMARY KEY(user_id,business_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE morrow_exchange_user_guard(user_id BIGINT NOT NULL,PRIMARY KEY(user_id)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
USE mall4cloud_user;
ALTER TABLE morrow_points_reservation ADD COLUMN purpose VARCHAR(24) NOT NULL DEFAULT 'PURCHASE';
USE mall4cloud_leaf;
INSERT IGNORE INTO leaf_alloc(biz_tag,max_id,step,description,random_step) VALUES('mall4cloud-exchange-product',1000000,100,'point exchange catalog identity',10);
USE mall4cloud_rbac;
INSERT INTO menu(parent_id,biz_type,permission,path,component,name,title,hidden,always_show,no_cache,breadcrumb,affix,seq)
 SELECT 0,2,'morrow:exchange:2','/__exchanges','Layout','MorrowExchanges','积分兑换配置',1,0,1,0,0,9999 WHERE NOT EXISTS(SELECT 1 FROM menu WHERE permission='morrow:exchange:2' AND biz_type=2);
INSERT IGNORE INTO menu_permission(menu_id,biz_type,permission,name,uri,method) SELECT MIN(menu_id),2,'p-exchange:read','兑换读取','/mall4cloud_product/p/exchanges',1 FROM menu WHERE permission='morrow:exchange:2' AND biz_type=2;
INSERT IGNORE INTO menu_permission(menu_id,biz_type,permission,name,uri,method) SELECT MIN(menu_id),2,'p-exchange:read','兑换分页','/mall4cloud_product/p/exchanges/**',1 FROM menu WHERE permission='morrow:exchange:2' AND biz_type=2;
INSERT IGNORE INTO menu_permission(menu_id,biz_type,permission,name,uri,method) SELECT MIN(menu_id),2,'p-exchange:write','兑换新建','/mall4cloud_product/p/exchanges',2 FROM menu WHERE permission='morrow:exchange:2' AND biz_type=2;
INSERT IGNORE INTO menu_permission(menu_id,biz_type,permission,name,uri,method) SELECT MIN(menu_id),2,'p-exchange:write','兑换修改','/mall4cloud_product/p/exchanges',3 FROM menu WHERE permission='morrow:exchange:2' AND biz_type=2;
INSERT IGNORE INTO menu_permission(menu_id,biz_type,permission,name,uri,method) SELECT MIN(menu_id),2,'p-exchange:delete','兑换删除','/mall4cloud_product/p/exchanges',4 FROM menu WHERE permission='morrow:exchange:2' AND biz_type=2;
