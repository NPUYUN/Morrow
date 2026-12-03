package com.mall4j.cloud.common.handler;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ResponseEnum;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.response.v1.ApiFieldError;
import com.mall4j.cloud.common.response.v1.V1ErrorCatalog;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class FieldErrorContractTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test void fieldErrorsSerializeExactlyTheThreeRequiredPropertiesForBothConstructors() throws Exception {
        var legacy = new ApiFieldError("phone", "请填写手机号");
        assertEquals("VALIDATION_FAILED", legacy.code());
        assertEquals(mapper.valueToTree(Map.of("field", "phone", "code", "VALIDATION_FAILED", "message", "请填写手机号")),
                mapper.readTree(mapper.writeValueAsBytes(legacy)));

        var business = ApiV1Exception.fieldError("OUT_OF_STOCK", "count", "库存不足").getFieldErrors().get(0);
        assertEquals(mapper.valueToTree(Map.of("field", "count", "code", "OUT_OF_STOCK", "message", "库存不足")),
                mapper.readTree(mapper.writeValueAsBytes(business)));
    }

    @Test void realExceptionAndResponseAdviceKeepFieldCodesOn422AndBusiness409() throws Exception {
        mvc().perform(post("/ua/field-contract/validation"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(result -> assertEquals(mapper.valueToTree(Map.of(
                        "field", "phone", "code", "VALIDATION_FAILED", "message", "请填写手机号")),
                        mapper.readTree(result.getResponse().getContentAsByteArray()).at("/details/fieldErrors/0")));
        mvc().perform(post("/ua/field-contract/stock"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OUT_OF_STOCK"))
                .andExpect(result -> assertEquals(mapper.valueToTree(Map.of(
                        "field", "count", "code", "OUT_OF_STOCK", "message", "库存不足")),
                        mapper.readTree(result.getResponse().getContentAsByteArray()).at("/details/fieldErrors/0")));
    }

    @Test void legacyValidationProjectionAlsoAddsTheRequiredDefaultFieldCode() throws Exception {
        mvc().perform(post("/ua/field-contract/legacy"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(result -> assertEquals(mapper.valueToTree(Map.of(
                        "field", "phone", "code", "VALIDATION_FAILED", "message", "请填写手机号")),
                        mapper.readTree(result.getResponse().getContentAsByteArray()).at("/details/fieldErrors/0")));
    }

    private MockMvc mvc() {
        var catalog = new V1ErrorCatalog(mapper);
        return MockMvcBuilders.standaloneSetup(new FieldErrorController())
                .setControllerAdvice(new DefaultExceptionHandlerConfig(catalog), new ApiContractResponseAdvice(mapper, catalog))
                .build();
    }

    @RestController
    static class FieldErrorController {
        @PostMapping("/ua/field-contract/{scenario}")
        public ServerResponseEntity<List<String>> reject(@PathVariable String scenario) {
            if ("legacy".equals(scenario)) {
                return ServerResponseEntity.fail(ResponseEnum.METHOD_ARGUMENT_NOT_VALID, List.of("phone:请填写手机号"));
            }
            if ("stock".equals(scenario)) throw ApiV1Exception.fieldError("OUT_OF_STOCK", "count", "库存不足");
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "phone", "请填写手机号");
        }
    }
}
