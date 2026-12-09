USE mall4cloud_product;

CREATE TABLE IF NOT EXISTS consumer_product_favorite (
    user_id BIGINT NOT NULL,
    spu_id BIGINT UNSIGNED NOT NULL,
    shop_id BIGINT NOT NULL,
    category_id BIGINT NOT NULL,
    spu_name VARCHAR(255) NOT NULL,
    shop_name VARCHAR(50) NOT NULL,
    main_img_url VARCHAR(2048) NOT NULL,
    price_fee BIGINT NOT NULL,
    market_price_fee BIGINT NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (user_id, spu_id),
    KEY idx_consumer_favorite_recent (user_id, created_at DESC, spu_id DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='消费者收藏，保留商品不可用时的最小展示快照';
