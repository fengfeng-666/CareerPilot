package com.careerpilot.common;

import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
public class JsonCodec {
    private final ObjectMapper mapper = new ObjectMapper();

    public String write(Object value) {
        return mapper.writeValueAsString(value);
    }

    public JsonNode read(String value) {
        return mapper.readTree(value);
    }

    public ObjectMapper mapper() {
        return mapper;
    }
}
