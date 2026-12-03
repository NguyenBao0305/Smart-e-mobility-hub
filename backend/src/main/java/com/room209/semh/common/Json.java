package com.room209.semh.common;

import java.util.*;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
public class Json {
  private final JsonMapper mapper = JsonMapper.builder().findAndAddModules().build();

  public String write(Object value) {
    return mapper.writeValueAsString(value);
  }

  public Object read(String value) {
    return mapper.readValue(value, Object.class);
  }

  @SuppressWarnings("unchecked")
  public Map<String, Object> object(Object value) {
    return (Map<String, Object>) read(value.toString());
  }

  public <T> T convert(Object value, Class<T> type) {
    return mapper.convertValue(value, type);
  }

  public <T> T read(String value, Class<T> type) {
    return mapper.readValue(value, type);
  }

  public String canonical(Object value) {
    return write(sorted(read(write(value))));
  }

  public String sanitized(Object value) {
    return write(redact(read(write(value))));
  }

  private Object redact(Object value) {
    if (value instanceof Map<?, ?> m) {
      var out = new LinkedHashMap<String, Object>();
      m.forEach((key, v) -> {
        String name = key.toString();
        out.put(
            name,
            Set.of(
                            "password",
                            "passwordhash",
                            "confirmpassword",
                            "token",
                            "secret",
                            "credential",
                            "authorization")
                        .contains(name.toLowerCase(Locale.ROOT))
                    || (name.equalsIgnoreCase("sessionId") && v instanceof String)
                ? "[REDACTED]"
                : redact(v));
      });
      return out;
    }
    if (value instanceof List<?> a) return a.stream().map(this::redact).toList();
    return value;
  }

  private Object sorted(Object value) {
    if (value instanceof Map<?, ?> m) {
      var out = new TreeMap<String, Object>();
      m.forEach((k, v) -> out.put(k.toString(), sorted(v)));
      return out;
    }
    if (value instanceof List<?> a) return a.stream().map(this::sorted).toList();
    return value;
  }
}
