package com.room209.semh.common;

import com.room209.semh.common.exception.BusinessException;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** PostgreSQL queries shared by the operational commands; callers own the transaction. */
@Component
public class Db {
  public final JdbcTemplate jdbc;

  public Db(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public Map<String, Object> row(String sql, Object... args) {
    var rows = rows(sql, args);
    if (rows.isEmpty()) throw new BusinessException(404, "NOT_FOUND", "Không tìm thấy dữ liệu");
    return rows.getFirst();
  }

  public List<Map<String, Object>> rows(String sql, Object... args) {
    var result = jdbc.queryForList(sql, args);
    for (var row : result)
      row.replaceAll((key, v) ->
          v instanceof java.sql.Timestamp t ? t.toInstant().atOffset(ZoneOffset.UTC) : v);
    return result;
  }

  public long count(String sql, Object... args) {
    return jdbc.queryForObject(sql, Long.class, args);
  }

  public static long id(Map<String, Object> r, String key) {
    return ((Number) r.get(key)).longValue();
  }

  public static BigDecimal decimal(Map<String, Object> r, String key) {
    return new BigDecimal(r.get(key).toString());
  }

  public static OffsetDateTime time(Object v) {
    if (v == null) return null;
    if (v instanceof OffsetDateTime t) return t;
    if (v instanceof java.sql.Timestamp t) return t.toInstant().atOffset(ZoneOffset.UTC);
    return OffsetDateTime.parse(v.toString());
  }

  public static Map<String, Object> map(Object... pairs) {
    Map<String, Object> m = new LinkedHashMap<>();
    for (int i = 0; i < pairs.length; i += 2) m.put(pairs[i].toString(), pairs[i + 1]);
    return m;
  }

  public static void check(boolean condition, String code, String message) {
    if (!condition) {
      int status =
          code.startsWith("INVALID_")
                  || java.util.Set.of(
                          "REASON_REQUIRED",
                          "MISSING_VERSION",
                          "VERSION_PAYLOAD_MISMATCH",
                          "MAINTENANCE_REQUIRED",
                          "UNKNOWN_SCENARIO")
                      .contains(code)
              ? 400
              : java.util.Set.of("OPERATOR_REQUIRED", "NOT_OWNER", "HOLD_OWNER_MISMATCH")
                      .contains(code)
                  ? 403
                  : code.equals("UNKNOWN_TARGET") ? 404 : 409;
      throw new BusinessException(status, code, message);
    }
  }

  public static void version(Map<String, Object> row, String field, Long expected) {
    check(
        expected != null && id(row, field) == expected,
        "VERSION_CONFLICT",
        "Dữ liệu đã thay đổi; hãy tải lại");
  }

  /** Same lock order for every OCC command, including charging power and alert evaluation. */
  public void lockNetwork() {
    jdbc.queryForList("select id from hubs order by id for update");
  }

  public OffsetDateTime now(Clock clock) {
    return OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
  }
}
