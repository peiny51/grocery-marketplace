package com.marketplace.product.service;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Validates flexible product attributes and SKU specifications. */
final class ProductValues {
    /** Rejects invalid keys and requires each value to be nonblank text, a number, or a boolean. */
    static void validate(JsonNode value, String field) {
        if (value == null || !value.isObject()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, field + " must be a JSON object.");
        }
        for (var entry : value.properties()) {
            var item = entry.getValue();
            String key = entry.getKey();
            boolean validValue = item.isBoolean() || item.isNumber()
                    || (item.isTextual() && !item.textValue().isBlank());
            if (key.isBlank() || !key.equals(key.strip()) || key.length() > 100 || !validValue) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid key or value in " + field + ".");
            }
        }
    }
}
