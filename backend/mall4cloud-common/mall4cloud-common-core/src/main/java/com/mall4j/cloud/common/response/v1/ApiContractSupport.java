package com.mall4j.cloud.common.response.v1;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.server.ServerHttpRequest;

import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

public final class ApiContractSupport {
    private ApiContractSupport() { }

    public static boolean isExternal(String path) {
        if (path == null) return false;
        String normalized = path.toLowerCase();
        return !normalized.contains("/feign/") && !normalized.startsWith("/feign")
                && !normalized.startsWith("/internal/") && !normalized.startsWith("/actuator/");
    }

    public static String requestId(HttpServletRequest request) {
        return safeRequestId(request == null ? null : request.getHeader("X-Request-Id"));
    }

    public static String requestId(ServerHttpRequest request) {
        return safeRequestId(request.getHeaders().getFirst("X-Request-Id"));
    }

    private static String safeRequestId(String value) {
        if (value != null && value.matches("[A-Za-z0-9_-]{1,80}")) return value;
        return "REQ_" + UUID.randomUUID().toString().replace("-", "");
    }

    /** Convert only identifier-shaped JSON properties; integer money and quantities stay numeric. */
    public static JsonNode stringifyIdentifiers(JsonNode input, ObjectMapper mapper) {
        JsonNode copy = input.deepCopy();
        convert(copy, null, mapper);
        return copy;
    }

    public static List<String> relatedIds(Object value, ObjectMapper mapper) {
        JsonNode tree = mapper.valueToTree(value);
        Set<String> found = new LinkedHashSet<>();
        collectIdFields(tree, null, found);
        if (value instanceof Iterable<?> values) {
            for (Object item : values) {
                String text = item == null ? "" : String.valueOf(item);
                if (text.matches("[1-9][0-9]{0,18}")) found.add(text);
            }
        }
        return found.stream().limit(50).toList();
    }

    private static void collectIdFields(JsonNode node, String property, Set<String> found) {
        if (node == null) return;
        if (node.isObject()) node.fields().forEachRemaining(entry -> collectIdFields(entry.getValue(), entry.getKey(), found));
        else if (node.isArray()) node.forEach(child -> collectIdFields(child, property, found));
        else if (property != null && isIdName(property) && (node.isIntegralNumber() || node.isTextual())
                && !node.asText().isBlank()) found.add(node.asText());
    }

    private static void convert(JsonNode node, String property, ObjectMapper mapper) {
        if (node instanceof ObjectNode object) {
            var fields = object.fields();
            List<String> names = new ArrayList<>();
            fields.forEachRemaining(entry -> names.add(entry.getKey()));
            for (String name : names) {
                JsonNode value = object.get(name);
                if (isIdName(name) && value != null) {
                    if (value.isIntegralNumber()) object.put(name, value.asText());
                    else if (value instanceof ArrayNode array) {
                        for (int i = 0; i < array.size(); i++) {
                            JsonNode item = array.get(i);
                            if (item != null && item.isIntegralNumber()) array.set(i, mapper.getNodeFactory().textNode(item.asText()));
                            else convert(item, name, mapper);
                        }
                    } else if (value.isObject()) stringifyIdValues(value);
                    else convert(value, name, mapper);
                } else convert(value, name, mapper);
            }
        } else if (node instanceof ArrayNode array) {
            for (JsonNode item : array) convert(item, property, mapper);
        }
    }

    private static void stringifyIdValues(JsonNode node) {
        if (node instanceof ObjectNode object) {
            var fields = object.fields();
            List<String> names = new ArrayList<>();
            fields.forEachRemaining(entry -> names.add(entry.getKey()));
            for (String name : names) {
                JsonNode value = object.get(name);
                if (value.isIntegralNumber()) object.put(name, value.asText());
                else stringifyIdValues(value);
            }
        } else if (node instanceof ArrayNode array) {
            for (int i = 0; i < array.size(); i++) {
                JsonNode value = array.get(i);
                if (value.isIntegralNumber()) array.set(i, com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.textNode(value.asText()));
                else stringifyIdValues(value);
            }
        }
    }

    private static boolean isIdName(String name) {
        return "id".equalsIgnoreCase(name) || name.endsWith("Id") || name.endsWith("Ids");
    }
}
