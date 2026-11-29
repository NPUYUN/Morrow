package com.mall4j.cloud.common.handler;

import cn.hutool.core.util.CharsetUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.common.exception.Mall4cloudException;
import com.mall4j.cloud.common.response.ResponseEnum;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.response.v1.ApiContractSupport;
import com.mall4j.cloud.common.response.v1.ApiError;
import com.mall4j.cloud.common.response.v1.ApiFieldError;
import com.mall4j.cloud.common.response.v1.ApiSuccess;
import com.mall4j.cloud.common.response.v1.V1ErrorCatalog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.PrintWriter;

/**
 * @author FrozenWatermelon
 * @date 2020/7/16
 */
@Component
public class HttpHandler {

	private static final Logger logger = LoggerFactory.getLogger(HttpHandler.class);

	@Autowired
	private ObjectMapper objectMapper;

	@Autowired
	private V1ErrorCatalog errorCatalog;

	public <T> void printServerResponseToWeb(ServerResponseEntity<T> serverResponseEntity) {
		if (serverResponseEntity == null) {
			logger.info("print obj is null");
			return;
		}

		ServletRequestAttributes requestAttributes = (ServletRequestAttributes) RequestContextHolder
				.getRequestAttributes();
		if (requestAttributes == null) {
			logger.error("requestAttributes is null, can not print to web");
			return;
		}
		HttpServletResponse response = requestAttributes.getResponse();
		HttpServletRequest request = requestAttributes.getRequest();
		if (response == null) {
			logger.error("httpServletResponse is null, can not print to web");
			return;
		}
		response.setCharacterEncoding(CharsetUtil.UTF_8);
		response.setContentType(MediaType.APPLICATION_JSON_VALUE);
		String requestId = ApiContractSupport.requestId(request);
		PrintWriter printWriter = null;
		try {
			printWriter = response.getWriter();
			if (!ApiContractSupport.isExternal(request.getRequestURI())) {
				printWriter.write(objectMapper.writeValueAsString(serverResponseEntity));
				return;
			}
			if (serverResponseEntity.isSuccess()) {
				response.setStatus(HttpServletResponse.SC_OK);
				Object data = objectMapper.convertValue(
						ApiContractSupport.stringifyIdentifiers(objectMapper.valueToTree(serverResponseEntity.getData()), objectMapper),
						Object.class);
				printWriter.write(objectMapper.writeValueAsString(ApiSuccess.of(data, requestId)));
				return;
			}
			String normalized = errorCatalog.normalizeLegacy(serverResponseEntity.getCode());
			java.util.List<ApiFieldError> fieldErrors = new java.util.ArrayList<>();
			if (serverResponseEntity.getData() instanceof java.util.List<?> values) {
				for (Object value : values) {
					if (value instanceof String text) {
						int delimiter = text.indexOf(':');
						if (delimiter > 0) fieldErrors.add(new ApiFieldError(text.substring(0, delimiter), text.substring(delimiter + 1)));
					}
				}
			}
			response.setStatus(errorCatalog.status(normalized));
			ApiError error = errorCatalog.error(normalized, requestId, fieldErrors,
					ApiContractSupport.relatedIds(serverResponseEntity.getData(), objectMapper));
			printWriter.write(objectMapper.writeValueAsString(error));
		}
		catch (IOException e) {
			throw new Mall4cloudException("io 异常", e);
		}
	}

}
