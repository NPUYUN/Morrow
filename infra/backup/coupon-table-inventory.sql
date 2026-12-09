SELECT table_name FROM information_schema.tables
WHERE table_schema='mall4cloud_multishop' AND table_type='BASE TABLE'
  AND (table_name LIKE '%coupon%' OR table_name LIKE '%activity%')
ORDER BY table_name;
