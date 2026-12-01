-- Add only the consumer after-sale identifier segment; preserve every existing allocator.
USE mall4cloud_leaf;
INSERT INTO leaf_alloc(biz_tag,max_id,step,description,random_step)
SELECT 'mall4cloud-order-aftersale',1,100,'order_aftersale.aftersale_id',10
WHERE NOT EXISTS (SELECT 1 FROM leaf_alloc WHERE biz_tag='mall4cloud-order-aftersale');
