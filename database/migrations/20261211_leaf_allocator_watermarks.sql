SET NAMES utf8mb4;
-- Legacy imports and local fixtures may be above a tag's initial next range.
-- Never reduce an allocator or rewrite business identities. Restart Leaf after
-- applying so previously cached ranges cannot allocate imported primary keys.
UPDATE mall4cloud_leaf.leaf_alloc SET max_id=GREATEST(max_id,(SELECT COALESCE(MAX(uid),0)+1 FROM mall4cloud_auth.auth_account)) WHERE biz_tag='mall4cloud-auth-account';
UPDATE mall4cloud_leaf.leaf_alloc SET max_id=GREATEST(max_id,(SELECT COALESCE(MAX(user_id),0)+1 FROM mall4cloud_user.`user`)) WHERE biz_tag='mall4cloud-user';
UPDATE mall4cloud_leaf.leaf_alloc SET max_id=GREATEST(max_id,(SELECT COALESCE(MAX(shop_user_id),0)+1 FROM mall4cloud_multishop.shop_user)) WHERE biz_tag='mall4cloud-multishop-user';
UPDATE mall4cloud_leaf.leaf_alloc SET max_id=GREATEST(max_id,(SELECT COALESCE(MAX(sys_user_id),0)+1 FROM mall4cloud_platform.sys_user)) WHERE biz_tag='mall4cloud-platform-user';
UPDATE mall4cloud_leaf.leaf_alloc SET max_id=GREATEST(max_id,(SELECT COALESCE(MAX(shop_id),0)+1 FROM mall4cloud_multishop.shop_detail)) WHERE biz_tag='mall4cloud-shop-detail';
UPDATE mall4cloud_leaf.leaf_alloc SET max_id=GREATEST(max_id,(SELECT COALESCE(MAX(application_id),0)+1 FROM mall4cloud_multishop.morrow_shop_application)) WHERE biz_tag='mall4cloud-shop-application';
UPDATE mall4cloud_leaf.leaf_alloc SET max_id=GREATEST(max_id,(SELECT COALESCE(MAX(order_id),0)+1 FROM mall4cloud_order.`order`)) WHERE biz_tag='mall4cloud-order';
UPDATE mall4cloud_leaf.leaf_alloc SET max_id=GREATEST(max_id,(SELECT COALESCE(MAX(aftersale_id),0)+1 FROM mall4cloud_order.order_aftersale)) WHERE biz_tag='mall4cloud-order-aftersale';
UPDATE mall4cloud_leaf.leaf_alloc SET max_id=GREATEST(max_id,(SELECT COALESCE(MAX(review_id),0)+1 FROM mall4cloud_product.consumer_review)) WHERE biz_tag='mall4cloud-consumer-review';
UPDATE mall4cloud_leaf.leaf_alloc SET max_id=GREATEST(max_id,(SELECT COALESCE(MAX(addr_id),0)+1 FROM mall4cloud_multishop.shop_return_address)) WHERE biz_tag='mall4cloud-shop-return-address';
UPDATE mall4cloud_leaf.leaf_alloc SET max_id=GREATEST(max_id,(SELECT COALESCE(MAX(coupon_id),0)+1 FROM mall4cloud_multishop.morrow_marketing_coupon)) WHERE biz_tag='mall4cloud-marketing-coupon';
UPDATE mall4cloud_leaf.leaf_alloc SET max_id=GREATEST(max_id,(SELECT COALESCE(MAX(coupon_instance_id),0)+1 FROM mall4cloud_multishop.morrow_marketing_coupon_instance)) WHERE biz_tag='mall4cloud-marketing-coupon-instance';
UPDATE mall4cloud_leaf.leaf_alloc SET max_id=GREATEST(max_id,(SELECT COALESCE(MAX(activity_id),0)+1 FROM mall4cloud_multishop.morrow_marketing_activity)) WHERE biz_tag='mall4cloud-marketing-activity';
UPDATE mall4cloud_leaf.leaf_alloc SET max_id=GREATEST(max_id,(SELECT COALESCE(MAX(exchange_product_id),0)+1 FROM mall4cloud_product.morrow_exchange_product)) WHERE biz_tag='mall4cloud-exchange-product';
