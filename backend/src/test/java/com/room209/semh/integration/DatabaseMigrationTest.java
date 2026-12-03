package com.room209.semh.integration;

import static org.junit.jupiter.api.Assertions.*;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationState;
import org.junit.jupiter.api.Test;

class DatabaseMigrationTest extends PostgresIntegrationTestSupport {

  @FunctionalInterface
  interface ScratchDbWork {
    void run(String jdbcUrl, Connection conn) throws Exception;
  }

  private void withScratchDatabase(ScratchDbWork work) throws Exception {
    String dbName = "semh_mig_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    try (Connection admin = embeddedPostgres().getPostgresDatabase().getConnection();
        Statement st = admin.createStatement()) {
      st.execute("CREATE DATABASE " + dbName);
    }
    String jdbcUrl = embeddedPostgres().getJdbcUrl("postgres", dbName);
    try {
      Flyway scratchFlyway =
          Flyway.configure()
              .dataSource(jdbcUrl, "postgres", "")
              .locations("classpath:db/migration")
              .baselineOnMigrate(false)
              .validateOnMigrate(true)
              .load();
      var first = scratchFlyway.migrate();
      assertEquals(2, first.migrationsExecuted, "Expected V1 and V2 migrations on clean DB");
      scratchFlyway.validate();
      try (Connection conn = DriverManager.getConnection(jdbcUrl, "postgres", "")) {
        work.run(jdbcUrl, conn);
      }
    } finally {
      try (Connection admin = embeddedPostgres().getPostgresDatabase().getConnection();
          Statement st = admin.createStatement()) {
        st.execute("DROP DATABASE IF EXISTS " + dbName + " WITH (FORCE)");
      }
    }
  }

  @Test
  void flywayMigratesValidatesAndReRunsIdempotently() throws Exception {
    withScratchDatabase(
        (jdbcUrl, conn) -> {
          Flyway secondFlyway =
              Flyway.configure()
                  .dataSource(jdbcUrl, "postgres", "")
                  .locations("classpath:db/migration")
                  .baselineOnMigrate(false)
                  .validateOnMigrate(true)
                  .load();
          secondFlyway.validate();
          var second = secondFlyway.migrate();
          assertEquals(0, second.migrationsExecuted, "Re-running migrate() must be idempotent");

          MigrationInfo[] applied = secondFlyway.info().applied();
          assertEquals(2, applied.length);
          assertEquals("1", applied[0].getVersion().getVersion());
          assertEquals("2", applied[1].getVersion().getVersion());
          assertEquals(MigrationState.SUCCESS, applied[0].getState());
          assertEquals(MigrationState.SUCCESS, applied[1].getState());
        });
  }

  @Test
  void schemaMatchesCh4TablesForeignKeysGistAndUniqueIndexes() throws Exception {
    withScratchDatabase(
        (jdbcUrl, conn) -> {
          Set<String> tables = new LinkedHashSet<>();
          try (Statement st = conn.createStatement();
              ResultSet rs =
                  st.executeQuery(
                      "SELECT table_name FROM information_schema.tables "
                          + "WHERE table_schema = 'public' AND table_type = 'BASE TABLE' "
                          + "AND table_name <> 'flyway_schema_history' ORDER BY table_name")) {
            while (rs.next()) {
              tables.add(rs.getString(1));
            }
          }
          Set<String> expectedTables =
              Set.of(
                  "audit_logs",
                  "charging_points",
                  "charging_sessions",
                  "demo_jobs",
                  "dispatch_order_items",
                  "dispatch_orders",
                  "hubs",
                  "incidents",
                  "operational_alerts",
                  "parking_spaces",
                  "processed_commands",
                  "reservations",
                  "resource_allocations",
                  "simulation_recommendations",
                  "simulation_runs",
                  "system_configs",
                  "telemetry_events",
                  "trips",
                  "user_sessions",
                  "users",
                  "vehicle_types",
                  "vehicles");
          assertEquals(22, tables.size(), "ch4_architecture.tex requires 22 business tables");
          assertEquals(expectedTables, tables);

          int fkCount =
              queryInt(
                  conn,
                  "SELECT count(*) FROM information_schema.table_constraints "
                      + "WHERE constraint_schema = 'public' AND constraint_type = 'FOREIGN KEY'");
          assertEquals(51, fkCount, "ch4_architecture.tex requires 51 foreign key constraints");

          int gistExt =
              queryInt(conn, "SELECT count(*) FROM pg_extension WHERE extname = 'btree_gist'");
          assertEquals(1, gistExt, "btree_gist extension must be installed");

          String allocExclDef =
              queryString(
                  conn,
                  "SELECT pg_get_constraintdef(c.oid) FROM pg_constraint c "
                      + "JOIN pg_class t ON t.oid = c.conrelid "
                      + "WHERE t.relname = 'resource_allocations' "
                      + "AND c.conname = 'excl_active_resource_allocation_overlap' "
                      + "AND c.contype = 'x'");
          assertNotNull(allocExclDef);
          assertTrue(
              allocExclDef.contains("EXCLUDE USING gist"),
              "Expected EXCLUDE USING gist on resource_allocations: " + allocExclDef);

          String alertIdxDef =
              queryString(
                  conn,
                  "SELECT indexdef FROM pg_indexes WHERE schemaname = 'public' "
                      + "AND tablename = 'operational_alerts' "
                      + "AND indexname = 'uq_operational_alerts_open_hub_category'");
          assertNotNull(alertIdxDef);
          assertTrue(alertIdxDef.contains("UNIQUE INDEX"), alertIdxDef);

          // Verify GiST exclusion rejects overlapping [start, end) while allowing adjacent [end, next)
          try (Statement st = conn.createStatement()) {
            st.execute(
                "INSERT INTO resource_allocations(hold_id, resource_type, resource_id, owner_user_id,"
                    + " allocation_mode, source_use_case, start_time, end_time, status) "
                    + "VALUES ('h-1', 'PARKING_SPACE', 6, 3, 'FUTURE', 'UC13', "
                    + "'2026-12-01T08:00:00Z', '2026-12-01T10:00:00Z', 'ACTIVE')");
            assertThrows(
                SQLException.class,
                () ->
                    st.execute(
                        "INSERT INTO resource_allocations(hold_id, resource_type, resource_id,"
                            + " owner_user_id, allocation_mode, source_use_case, start_time,"
                            + " end_time, status) VALUES ('h-2', 'PARKING_SPACE', 6, 4, 'FUTURE',"
                            + " 'UC13', '2026-12-01T09:30:00Z', '2026-12-01T11:00:00Z', 'ACTIVE')"),
                "Overlapping ACTIVE intervals must fail GiST exclusion constraint");
            st.execute(
                "INSERT INTO resource_allocations(hold_id, resource_type, resource_id, owner_user_id,"
                    + " allocation_mode, source_use_case, start_time, end_time, status) "
                    + "VALUES ('h-3', 'PARKING_SPACE', 6, 4, 'FUTURE', 'UC13', "
                    + "'2026-12-01T10:00:00Z', '2026-12-01T12:00:00Z', 'ACTIVE')");
          }

          // Verify partial unique index allows only 1 OPEN alert per (hub, category)
          try (Statement st = conn.createStatement()) {
            st.execute(
                "INSERT INTO operational_alerts(hub_id, resource_category, status, occupancy_percent,"
                    + " threshold_percent, config_version) VALUES (1, 'PARKING', 'OPEN', 90.00, 85, 1)");
            assertThrows(
                SQLException.class,
                () ->
                    st.execute(
                        "INSERT INTO operational_alerts(hub_id, resource_category, status,"
                            + " occupancy_percent, threshold_percent, config_version) "
                            + "VALUES (1, 'PARKING', 'OPEN', 92.00, 85, 1)"),
                "Second OPEN alert for same hub & category must fail unique partial index");
          }
        });
  }

  @Test
  void v2SeedCountsBcryptPasswordsAndSequencesAreAligned() throws Exception {
    withScratchDatabase(
        (jdbcUrl, conn) -> {
          assertEquals(4, queryInt(conn, "SELECT count(*) FROM users"));
          assertEquals(4, queryInt(conn, "SELECT count(*) FROM hubs"));
          assertEquals(2, queryInt(conn, "SELECT count(*) FROM vehicle_types"));
          assertEquals(26, queryInt(conn, "SELECT count(*) FROM parking_spaces"));
          assertEquals(16, queryInt(conn, "SELECT count(*) FROM vehicles"));
          assertEquals(
              1,
              queryInt(
                  conn,
                  "SELECT count(*) FROM vehicles WHERE code='PEV-09' AND ownership_type='PRIVATE'"));
          assertEquals(14, queryInt(conn, "SELECT count(*) FROM charging_points"));
          assertEquals(
              1, queryInt(conn, "SELECT count(*) FROM incidents WHERE code='INC-2026-014'"));
          assertEquals(
              1, queryInt(conn, "SELECT count(*) FROM simulation_runs WHERE run_code='RUN-2026-001'"));
          assertEquals(1, queryInt(conn, "SELECT count(*) FROM system_configs WHERE id=1"));

          try (Statement st = conn.createStatement();
              ResultSet rs = st.executeQuery("SELECT email, password_hash FROM users ORDER BY id")) {
            int matched = 0;
            while (rs.next()) {
              String email = rs.getString("email");
              String hash = rs.getString("password_hash");
              assertTrue(
                  encoder.matches("Demo@123", hash),
                  "BCrypt Demo@123 mismatch for seeded user " + email);
              matched++;
            }
            assertEquals(4, matched);
          }

          // Verify setval sequences advance cleanly past seeded MAX(id)
          List<String> seededTables =
              List.of(
                  "users",
                  "hubs",
                  "vehicle_types",
                  "parking_spaces",
                  "vehicles",
                  "charging_points",
                  "resource_allocations",
                  "reservations",
                  "trips",
                  "charging_sessions",
                  "incidents",
                  "simulation_runs",
                  "simulation_recommendations");
          for (String table : seededTables) {
            long maxId = queryLong(conn, "SELECT COALESCE(MAX(id), 0) FROM " + table);
            long nextVal;
            try (PreparedStatement ps =
                    conn.prepareStatement(
                        "SELECT nextval(pg_get_serial_sequence(?, 'id'))")) {
              ps.setString(1, table);
              try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                nextVal = rs.getLong(1);
              }
            }
            assertTrue(
                nextVal > maxId,
                "Sequence for " + table + " nextval=" + nextVal + " must exceed maxId=" + maxId);
          }
        });
  }

  private static int queryInt(Connection conn, String sql) throws SQLException {
    try (Statement st = conn.createStatement();
        ResultSet rs = st.executeQuery(sql)) {
      assertTrue(rs.next());
      return rs.getInt(1);
    }
  }

  private static long queryLong(Connection conn, String sql) throws SQLException {
    try (Statement st = conn.createStatement();
        ResultSet rs = st.executeQuery(sql)) {
      assertTrue(rs.next());
      return rs.getLong(1);
    }
  }

  private static String queryString(Connection conn, String sql) throws SQLException {
    try (Statement st = conn.createStatement();
        ResultSet rs = st.executeQuery(sql)) {
      return rs.next() ? rs.getString(1) : null;
    }
  }
}
