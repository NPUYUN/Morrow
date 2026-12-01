-- Target database: mall4cloud_leaf. Adds a dedicated Leaf segment key without resetting
-- existing segment state; migration is safe to re-run.
USE mall4cloud_leaf;
INSERT INTO leaf_alloc(biz_tag,max_id,step,description,random_step)
SELECT 'mall4cloud-consumer-review',1,100,'consumer_review.review_id',10
WHERE NOT EXISTS (SELECT 1 FROM leaf_alloc WHERE biz_tag='mall4cloud-consumer-review');
