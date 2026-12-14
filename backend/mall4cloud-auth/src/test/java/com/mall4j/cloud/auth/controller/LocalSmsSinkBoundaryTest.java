package com.mall4j.cloud.auth.controller;

import com.mall4j.cloud.auth.service.sms.TestSinkSmsSender;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.handler.DefaultExceptionHandlerConfig;
import com.mall4j.cloud.common.response.v1.V1ErrorCatalog;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class LocalSmsSinkBoundaryTest {
    @Test void directLoopbackCanReadOnlyItsExplicitSyntheticRequest() {
        var sender = new TestSinkSmsSender(); sender.send("19900000001", "123456", "request-1");
        var request = new MockHttpServletRequest(); request.setRemoteAddr("127.0.0.1");
        assertEquals("TEST_SINK_NO_DELIVERY", new LocalSmsSinkController(sender).read("19900000001", "request-1", request).get("mode"));
    }
    @Test void remoteAndForwardedConnectionsCannotReadCodesEvenWhenSocketPeerIsLocal() {
        var sender = new TestSinkSmsSender(); sender.send("19900000001", "123456", "request-1");
        var controller = new LocalSmsSinkController(sender);
        for (String header : new String[]{"Forwarded", "X-Forwarded-For", "X-Forwarded-Host", "X-Forwarded-Proto"}) {
            var request = new MockHttpServletRequest(); request.setRemoteAddr("127.0.0.1"); request.addHeader(header, "anything");
            assertEquals("NOT_FOUND", assertThrows(ApiV1Exception.class,
                    () -> controller.read("19900000001", "request-1", request)).getCode());
        }
        var request = new MockHttpServletRequest(); request.setRemoteAddr("203.0.113.1");
        assertEquals("NOT_FOUND", assertThrows(ApiV1Exception.class,
                () -> controller.read("19900000001", "request-1", request)).getCode());
    }

    @Test void forwardedRejectionKeepsHttp404ThroughTheRealGlobalExceptionHandler() throws Exception {
        var sender = new TestSinkSmsSender(); sender.send("19900000001", "123456", "request-1");
        var mvc = MockMvcBuilders.standaloneSetup(new LocalSmsSinkController(sender))
                .setControllerAdvice(new DefaultExceptionHandlerConfig(new V1ErrorCatalog(new ObjectMapper())))
                .build();
        String path = "/ua/local-test/sms/19900000001/request-1";
        for (String header : new String[]{"Forwarded", "X-Forwarded-For", "X-Forwarded-Host", "X-Forwarded-Proto"}) {
            mvc.perform(get(path).header(header, "anything").with(request -> {
                request.setRemoteAddr("127.0.0.1"); return request;
            })).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"))
                    .andExpect(jsonPath("$.data").isEmpty());
        }
        mvc.perform(get(path).with(request -> { request.setRemoteAddr("127.0.0.1"); return request; }))
                .andExpect(status().isOk()).andExpect(jsonPath("$.mode").value("TEST_SINK_NO_DELIVERY"));
    }
}
