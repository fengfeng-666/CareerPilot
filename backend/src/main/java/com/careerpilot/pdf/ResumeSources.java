package com.careerpilot.pdf;

import com.careerpilot.common.JsonCodec;
import java.util.*;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** Field locators use stable entry IDs, so reordering/removing entries cannot reassign evidence. */
@Component
public class ResumeSources {
    private final JsonCodec json;

    public ResumeSources(JsonCodec json) {
        this.json = json;
    }

    public Map<String, JsonNode> leaves(JsonNode content) {
        var result = new LinkedHashMap<String, JsonNode>();
        walk(content, "/content", result);
        return result;
    }

    private void walk(JsonNode node, String path, Map<String, JsonNode> out) {
        if (node == null || node.isNull() || node.isMissingNode()) return;
        if (node.isObject()) {
            node.properties().forEach(entry -> {
                if (!entry.getKey().equals("id")) walk(entry.getValue(), path + "/" + escape(entry.getKey()), out);
            });
        } else if (node.isArray()) {
            int index = 0;
            for (var child : node) {
                String key = child.isObject() && child.path("id").isString() ? child.path("id").asString() : String.valueOf(index);
                walk(child, path + "/" + escape(key), out);
                index++;
            }
        } else if (node.isString() && !node.asString().isBlank()) {
            out.put(path, node);
        }
    }

    public static String escape(String value) {
        return value.replace("~", "~0").replace("/", "~1");
    }

    public List<Map<String, Object>> imported(JsonNode draft, JsonNode edited, JsonNode original, JsonNode mappings) {
        var out = new ArrayList<Map<String, Object>>();
        var used = new LinkedHashSet<String>();
        var old = leaves(draft);
        for (var field : leaves(edited).entrySet()) {
            String path = field.getKey();
            List<String> refs = new ArrayList<>();
            for (var ref : mappings.path(path)) refs.add(ref.asString());
            used.addAll(refs);
            boolean equal = field.getValue().equals(old.get(path));
            String origin = refs.isEmpty() ? "USER_INPUT" : equal ? "FILE_EXTRACT" : "USER_CORRECTION";
            out.add(source(origin, field.getValue().asString(), path, refs));
        }
        for (var source : original) if (used.contains(source.path("id").asString())) out.add(toMap(source));
        return out;
    }

    public List<Map<String, Object>> edited(JsonNode previous, JsonNode content, JsonNode previousSources) {
        var old = leaves(previous);
        var out = new ArrayList<Map<String, Object>>();
        for (var source : previousSources) {
            if (source.path("originType").asString().equals("FILE_EXTRACT")
                    && !source.path("locator").asString().startsWith("/content/")) {
                out.add(toMap(source));
            }
        }
        for (var field : leaves(content).entrySet()) {
            var prior = new ArrayList<JsonNode>();
            for (var source : previousSources) {
                if (source.path("locator").asString().equals(field.getKey())) prior.add(source);
            }
            if (field.getValue().equals(old.get(field.getKey())) && !prior.isEmpty()) {
                prior.forEach(source -> out.add(toMap(source)));
                continue;
            }
            var refs = new LinkedHashSet<String>();
            prior.forEach(source -> source.path("derivedFromSourceIds").forEach(ref -> refs.add(ref.asString())));
            out.add(source(refs.isEmpty() ? "USER_INPUT" : "USER_CORRECTION",
                    field.getValue().asString(), field.getKey(), new ArrayList<>(refs)));
        }
        return out;
    }

    private Map<String, Object> source(String type, String text, String path, List<String> refs) {
        return Map.of("id", UUID.randomUUID().toString(), "originType", type,
                "text", text, "locator", path, "derivedFromSourceIds", refs);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> toMap(JsonNode node) {
        return json.mapper().convertValue(node, Map.class);
    }
}
