package com.mall4j.cloud.product.controller.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.product.vo.ProductAvailabilityVO;
import com.mall4j.cloud.api.product.vo.SpuAttrValueVO;
import com.mall4j.cloud.api.product.vo.SpuVO;
import com.mall4j.cloud.common.handler.ApiContractResponseAdvice;
import com.mall4j.cloud.common.handler.DefaultExceptionHandlerConfig;
import com.mall4j.cloud.common.response.v1.V1ErrorCatalog;
import com.mall4j.cloud.product.mapper.SkuStockMapper;
import com.mall4j.cloud.product.model.SkuStock;
import com.mall4j.cloud.product.service.ConsumerReviewService;
import com.mall4j.cloud.product.service.ProductAvailabilityService;
import com.mall4j.cloud.product.service.PublicBrandService;
import com.mall4j.cloud.product.service.SkuService;
import com.mall4j.cloud.product.service.SpuService;
import com.mall4j.cloud.product.vo.app.SkuAppVO;
import com.mall4j.cloud.product.vo.consumer.ReviewSummaryVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;
import static org.springframework.test.util.ReflectionTestUtils.setField;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class PublicCatalogContractTest {
    private final SpuController products = new SpuController();
    private final SpuService spuService = mock(SpuService.class);
    private JdbcTemplate jdbc;
    private MockMvc mvc;

    @BeforeEach void setup() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
        var brands = new BrandController();
        setField(brands, "publicBrands", new PublicBrandService(jdbc));
        setField(products, "spuService", spuService);
        var mapper = new ObjectMapper();
        var catalog = new V1ErrorCatalog(mapper);
        mvc = MockMvcBuilders.standaloneSetup(products, brands)
                .setControllerAdvice(new DefaultExceptionHandlerConfig(catalog), new ApiContractResponseAdvice(mapper, catalog))
                .build();
    }

    @Test void invalidInputsAreRejectedBeforeDatabaseAccess() throws Exception {
        for (String url : List.of("/ua/spu/prod_info?spuId=0", "/ua/brand/page?pageSize=0",
                "/ua/brand/page?pageNum=501", "/ua/brand/page?pageSize=101", "/ua/brand/page?categoryId=0")) {
            mvc.perform(get(url)).andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        verifyNoInteractions(spuService);
    }

    @Test void pagesActiveBrandsBeforeCollectingAllTheirCategoryIds() throws Exception {
        jdbc.execute("CREATE TABLE brand(brand_id BIGINT,name VARCHAR(20),first_letter VARCHAR(1),"
                + "logo_file_id BIGINT,img_url VARCHAR(120),seq INT,status INT,version INT)");
        jdbc.execute("CREATE TABLE category_brand(brand_id BIGINT,category_id BIGINT)");
        jdbc.update("INSERT INTO brand VALUES (12,'A','A',101,'https://example.com/a',1,1,2),"
                + "(13,'B','B',102,'https://example.com/b',2,0,1), (14,'C','C',103,'https://example.com/c',3,1,1)");
        jdbc.update("INSERT INTO category_brand VALUES (12,31),(12,32),(13,31),(14,32)");
        mvc.perform(get("/ua/brand/page?categoryId=31&pageSize=1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.pageNum").value(1)).andExpect(jsonPath("$.data.pageSize").value(1))
                .andExpect(jsonPath("$.data.list[0].brandId").value("12"))
                .andExpect(jsonPath("$.data.list[0].logoFileId").value("101"))
                .andExpect(jsonPath("$.data.list[0].categoryIds[1]").value("32"))
                .andExpect(jsonPath("$.data.list[0].categories").doesNotExist());
        mvc.perform(get("/ua/brand/page?categoryId=33")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.pageSize").value(20)).andExpect(jsonPath("$.data.pages").value(0))
                .andExpect(jsonPath("$.data.list").isEmpty());
    }

    @Test void detailUsesCurrentInventoryAndOnlyPublicSkuAndAttributeFields() throws Exception {
        var skus = mock(SkuService.class);
        var inventory = mock(SkuStockMapper.class);
        var availability = mock(ProductAvailabilityService.class);
        var reviews = mock(ConsumerReviewService.class);
        setField(products, "skuService", skus);
        setField(products, "skuStockMapper", inventory);
        setField(products, "productAvailabilityService", availability);
        setField(products, "consumerReviewService", reviews);
        var spu = new SpuVO();
        spu.setSpuId(12L);
        spu.setMainImgUrl("https://example.com/product.jpg");
        var attr = new SpuAttrValueVO();
        attr.setAttrName("颜色");
        attr.setAttrValueName("蓝色");
        spu.setSpuAttrValues(List.of(attr));
        when(spuService.getBySpuId(12L)).thenReturn(spu);
        var sku = new SkuAppVO();
        sku.setSkuId(15L);
        sku.setSpuId(12L);
        sku.setPriceFee(1900L);
        sku.setStock(92);
        when(skus.getSkuBySpuId(12L)).thenReturn(List.of(sku));
        var stock = new SkuStock();
        stock.setSkuId(15L);
        stock.setStock(2);
        stock.setActualStock(5);
        stock.setLockStock(3);
        stock.setVersion(7);
        when(inventory.listActiveBySpuId(12L)).thenReturn(List.of(stock));
        var state = new ProductAvailabilityVO();
        state.setSaleStatus("OFF_SHELF");
        when(availability.getSpuSaleability(12L)).thenReturn(state);
        when(reviews.summary(12L)).thenReturn(new ReviewSummaryVO(0, 0.0));
        mvc.perform(get("/ua/spu/prod_info?spuId=12")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.skus[0].stock").value(2))
                .andExpect(jsonPath("$.data.skus[0].reservedStock").value(3))
                .andExpect(jsonPath("$.data.skus[0].actualStock").value(5))
                .andExpect(jsonPath("$.data.skus[0].version").value(7))
                .andExpect(jsonPath("$.data.skus[0].imgUrl").value(spu.getMainImgUrl()))
                .andExpect(jsonPath("$.data.skus[0].properties").value("-"))
                .andExpect(jsonPath("$.data.skus[0].spuId").doesNotExist())
                .andExpect(jsonPath("$.data.images[0]").value(spu.getMainImgUrl()))
                .andExpect(jsonPath("$.data.spuAttrValues").doesNotExist())
                .andExpect(jsonPath("$.data.attributes[0].value").value("蓝色"))
                .andExpect(jsonPath("$.data.returnPolicy.supportsSevenDay").value(false));
        assertEquals(92, sku.getStock());
    }
}
