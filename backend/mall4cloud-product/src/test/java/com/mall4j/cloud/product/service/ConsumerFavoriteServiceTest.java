package com.mall4j.cloud.product.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.multishop.feign.ShopDetailFeignClient;
import com.mall4j.cloud.api.product.vo.ProductAvailabilityVO;
import com.mall4j.cloud.api.product.vo.SpuVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.product.dto.consumer.ConsumerFavoriteSet;
import com.mall4j.cloud.product.mapper.ConsumerFavoriteMapper;
import com.mall4j.cloud.product.mapper.SpuMapper;
import org.junit.jupiter.api.*;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ConsumerFavoriteServiceTest {
    private final SpuMapper products = mock(SpuMapper.class);
    private final ProductAvailabilityService availability = mock(ProductAvailabilityService.class);
    private final ShopDetailFeignClient shops = mock(ShopDetailFeignClient.class);
    private final ConsumerPricingProjection prices = mock(ConsumerPricingProjection.class);
    private ConsumerFavoriteMapper mapper;
    private ConsumerFavoriteService service;
    private JdbcTemplate jdbc;
    private TransactionTemplate tx;
    private SpuVO product;

    @BeforeEach void database() throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000", "sa", "");
        jdbc = new JdbcTemplate(source); tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        jdbc.execute("CREATE TABLE consumer_product_favorite(user_id BIGINT,spu_id BIGINT,shop_id BIGINT,category_id BIGINT,spu_name VARCHAR(255),shop_name VARCHAR(50),main_img_url VARCHAR(2048),price_fee BIGINT,market_price_fee BIGINT,created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,PRIMARY KEY(user_id,spu_id))");
        jdbc.execute("CREATE TABLE spu(spu_id BIGINT PRIMARY KEY,name VARCHAR(255),shop_id BIGINT,category_id BIGINT,shop_category_id BIGINT,price_fee BIGINT,market_price_fee BIGINT,main_img_url VARCHAR(2048),status INT,review_status VARCHAR(30))");
        jdbc.execute("CREATE TABLE spu_extension(spu_id BIGINT PRIMARY KEY,sale_num INT)");
        jdbc.execute("CREATE TABLE sku(sku_id BIGINT PRIMARY KEY,spu_id BIGINT,status INT)");
        jdbc.execute("CREATE TABLE sku_stock(sku_id BIGINT PRIMARY KEY,stock INT)");
        jdbc.update("INSERT INTO spu VALUES(100,'当前商品',10,20,30,1250,1500,'https://images.example/current.png',1,'APPROVED')");
        jdbc.update("INSERT INTO sku VALUES(101,100,1)"); jdbc.update("INSERT INTO sku_stock VALUES(101,4)");
        var config = new MybatisConfiguration(); config.setMapUnderscoreToCamelCase(true); config.addMapper(ConsumerFavoriteMapper.class);
        var factory = new MybatisSqlSessionFactoryBean(); factory.setDataSource(source); factory.setConfiguration(config);
        mapper = new SqlSessionTemplate(factory.getObject()).getMapper(ConsumerFavoriteMapper.class);
        service = new ConsumerFavoriteService(mapper, products, availability, shops);
        org.springframework.test.util.ReflectionTestUtils.setField(service,"prices",prices);
        when(prices.minimum(anyLong(),eq(100L))).thenAnswer(call -> jdbc.queryForObject("SELECT price_fee FROM spu WHERE spu_id=100",Long.class));
        product = new SpuVO(); product.setSpuId(100L); product.setName("收藏快照"); product.setShopId(10L); product.setCategoryId(20L);
        product.setMainImgUrl("https://images.example/snapshot.png"); product.setPriceFee(1000L); product.setMarketPriceFee(1500L);
        when(products.getBySpuId(100L)).thenReturn(product);
        when(availability.getSpuSaleabilityForSnapshot(any())).thenAnswer(call -> {
            var state = new ProductAvailabilityVO(); state.setAvailable(true); state.setSaleStatus("ON_SALE"); return state;
        });
        when(shops.getShopNameByShopId(10L)).thenReturn(ServerResponseEntity.success("测试店铺")); identity(1, 0);
    }
    @AfterEach void clean() { AuthUserContext.clean(); }
    private void identity(long id,int type) { var user = new UserInfoInTokenBO(); user.setUserId(id); user.setSysType(type); AuthUserContext.set(user); }
    private ConsumerFavoriteSet input(boolean selected) { var value = new ConsumerFavoriteSet(); value.setSpuId("100"); value.setSelected(selected); return value; }
    private void select() { tx.execute(s -> service.set(input(true))); }

    @Test void targetSelectionIsIdempotentAndEveryReadWriteUsesLoggedInOwner() {
        select(); select(); assertEquals(1, service.page(1,20).total()); assertTrue(service.get("100").selected());
        identity(2,0); assertFalse(service.get("100").selected()); assertTrue(service.page(1,20).list().isEmpty());
        tx.execute(s -> service.set(input(false))); identity(1,0); assertTrue(service.get("100").selected());
        tx.execute(s -> service.set(input(false))); tx.execute(s -> service.set(input(false)));
        assertEquals(0, mapper.count(1)); assertFalse(service.get("100").selected());
    }

    @Test void concurrentSelectsKeepOneRowAndDeselectDoesNotRequireAStillAvailableProduct() throws Exception {
        var start = new CountDownLatch(1); var pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<?>> replies = new ArrayList<>();
            for (int i=0;i<2;i++) replies.add(pool.submit(() -> { identity(1,0); try {start.await(); select();}
                catch (InterruptedException error) { throw new RuntimeException(error); } finally {AuthUserContext.clean();} }));
            start.countDown(); for (var reply : replies) reply.get(15,TimeUnit.SECONDS);
            assertEquals(1,mapper.count(1));
        } finally { pool.shutdownNow(); }
        when(products.getBySpuId(100L)).thenReturn(null);
        tx.execute(s -> service.set(input(false))); assertEquals(0,mapper.count(1));
    }

    @Test void currentPriceWinsAndDeletedProductsRetainTheirSavedUnavailableCard() {
        select(); var current = service.page(1,20).list().get(0);
        assertEquals(1250,current.priceFee()); assertEquals("当前商品",current.spuName()); assertTrue(current.hasStock());
        jdbc.update("DELETE FROM spu WHERE spu_id=100"); var deleted = service.page(1,20).list().get(0);
        assertEquals("100",deleted.spuId()); assertEquals("收藏快照",deleted.spuName()); assertEquals("测试店铺",deleted.shopName());
        assertEquals(1000,deleted.priceFee()); assertEquals("DELETED",deleted.saleStatus()); assertFalse(deleted.hasStock());
        assertEquals("商品已删除",deleted.unavailableReason()); assertEquals("20",deleted.categoryId());
    }

    @Test void closedOrUnapprovedProductsCannotBeNewlySelected() {
        var closed = new ProductAvailabilityVO(); closed.setAvailable(false); closed.setSaleStatus("SHOP_CLOSED");
        when(availability.getSpuSaleabilityForSnapshot(any())).thenReturn(closed);
        assertEquals("NOT_FOUND",assertThrows(ApiV1Exception.class,this::select).getCode()); assertEquals(0,mapper.count(1));
        verifyNoInteractions(shops);
    }

    @Test void rejectsOtherIdentityTypesMalformedIdsAndPagination() {
        for (int type : List.of(1,2)) {identity(1,type); assertEquals("FORBIDDEN",assertThrows(ApiV1Exception.class,() -> service.get("100")).getCode());}
        identity(1,0);
        for (String id : List.of("0","-1","1.0","9223372036854775808"))
            assertEquals("VALIDATION_FAILED",assertThrows(ApiV1Exception.class,() -> service.get(id)).getCode());
        assertThrows(ApiV1Exception.class,() -> service.page(0,20)); assertThrows(ApiV1Exception.class,() -> service.page(1,101));
        assertEquals(0,mapper.count(1));
    }

    @Test void requestDeserializationRejectsForeignOwnerFieldsAndNumericOrStringCoercion() throws Exception {
        var json = new ObjectMapper();
        for (String body : List.of("{\"spuId\":\"100\",\"selected\":true,\"userId\":\"2\"}",
                "{\"spuId\":\"100\",\"selected\":true,\"shopId\":\"2\"}",
                "{\"spuId\":100,\"selected\":true}","{\"spuId\":\"100\",\"selected\":1}",
                "{\"spuId\":\"100\",\"selected\":\"true\"}"))
            assertThrows(JsonMappingException.class,() -> json.readValue(body,ConsumerFavoriteSet.class));
        assertTrue(json.readValue("{\"spuId\":\"100\",\"selected\":true}",ConsumerFavoriteSet.class).getSelected());
    }
}
