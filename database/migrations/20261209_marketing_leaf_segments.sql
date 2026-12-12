-- Register dedicated marketing IDs without resetting existing Leaf allocation ranges.
USE mall4cloud_leaf;
INSERT INTO leaf_alloc(biz_tag,max_id,step,description,random_step)
SELECT 'mall4cloud-marketing-coupon',1,100,'morrow_marketing_coupon.coupon_id',10
WHERE NOT EXISTS (SELECT 1 FROM leaf_alloc WHERE biz_tag='mall4cloud-marketing-coupon');
INSERT INTO leaf_alloc(biz_tag,max_id,step,description,random_step)
SELECT 'mall4cloud-marketing-coupon-instance',1,100,'morrow_marketing_coupon_instance.coupon_instance_id',10
WHERE NOT EXISTS (SELECT 1 FROM leaf_alloc WHERE biz_tag='mall4cloud-marketing-coupon-instance');
