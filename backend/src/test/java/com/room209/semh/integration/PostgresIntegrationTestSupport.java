package com.room209.semh.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.room209.semh.api.dto.common.ResourceVersionRef;
import com.room209.semh.common.Db;
import com.room209.semh.common.Json;
import com.room209.semh.service.AuditService;
import com.room209.semh.service.ResourceAllocationService;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Shared PostgreSQL-backed Spring Boot integration test base using an isolated EmbeddedPostgres
 * singleton, controllable {@link MutableClock}, per-test Flyway reset, and HTTP/CSRF helpers.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {"semh.jobs-enabled=false", "semh.mode=TESTING"})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Import(PostgresIntegrationTestSupport.TimeConfig.class)
public abstract class PostgresIntegrationTestSupport {

  private static final EmbeddedPostgres POSTGRES = startPostgres();

  private static EmbeddedPostgres startPostgres() {
    try {
      return EmbeddedPostgres.builder().setPort(0).start();
    } catch (Exception e) {
      throw new ExceptionInInitializerError(e);
    }
  }

  protected static EmbeddedPostgres embeddedPostgres() {
    return POSTGRES;
  }

  @DynamicPropertySource
  static void database(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl("postgres", "postgres"));
    registry.add("spring.datasource.username", () -> "postgres");
    registry.add("spring.datasource.password", () -> "");
  }

  @TestConfiguration
  public static class TimeConfig {
    @Bean
    @Primary
    public MutableClock mutableClock() {
      return new MutableClock();
    }
  }

  /** Controllable UTC clock injected as the primary {@link Clock} bean for integration tests. */
  public static class MutableClock extends Clock {
    public volatile Instant instant = Instant.now();

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return instant;
    }

    public void advance(long seconds) {
      instant = instant.plusSeconds(seconds);
    }

    public void set(Instant target) {
      instant = Objects.requireNonNull(target, "target");
    }
  }

  @Autowired protected Db db;
  @Autowired protected AuditService audits;
  @PersistenceContext protected EntityManager entities;
  @Autowired protected Json json;
  @Autowired protected MutableClock clock;
  @Autowired protected Flyway flyway;
  @Autowired protected BCryptPasswordEncoder encoder;
  @LocalServerPort protected int port;
  @Autowired protected PlatformTransactionManager manager;

  @BeforeEach
  protected void resetDatabase() {
    Flyway f =
        Flyway.configure()
            .dataSource(POSTGRES.getJdbcUrl("postgres", "postgres"), "postgres", "")
            .cleanDisabled(false)
            .load();
    f.clean();
    f.migrate();
    clock.instant = Instant.now();
    var now = OffsetDateTime.now(clock);
    db.jdbc.update("update hubs set last_telemetry_at=?", now);
    db.jdbc.update("update vehicles set last_telemetry_at=?", now);
    db.jdbc.update("update charging_points set last_telemetry_at=?", now);
    db.jdbc.update("update parking_spaces set last_updated_at=?", now);
  }

  protected String baseUrl() {
    return "http://localhost:" + port;
  }

  protected HttpClient client() {
    return HttpClient.newBuilder()
        .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL))
        .build();
  }

  protected HttpClient httpClient() {
    return client();
  }

  protected Map<String, Object> csrf(HttpClient client) throws Exception {
    return json.object(http(client, "GET", "/api/v1/auth/csrf", null, null).body());
  }

  protected HttpResponse<String> http(HttpClient client, String method, String path)
      throws Exception {
    return http(client, method, path, null, null);
  }

  protected HttpResponse<String> http(HttpClient client, String method, String path, Object body)
      throws Exception {
    return http(client, method, path, body, null);
  }

  protected HttpResponse<String> http(
      HttpClient client, String method, String path, Object body, Map<String, ?> csrf)
      throws Exception {
    String url =
        path.startsWith("http://") || path.startsWith("https://")
            ? path
            : baseUrl() + (path.startsWith("/") ? path : "/" + path);
    var builder = HttpRequest.newBuilder(URI.create(url)).header("Content-Type", "application/json");
    if (csrf != null) {
      builder.header(csrf.get("headerName").toString(), csrf.get("token").toString());
    }
    String upperMethod = method.toUpperCase(Locale.ROOT);
    if (upperMethod.equals("GET")) {
      builder.GET();
    } else {
      var publisher =
          body == null
              ? HttpRequest.BodyPublishers.noBody()
              : HttpRequest.BodyPublishers.ofString(json.write(body));
      builder.method(upperMethod, publisher);
    }
    return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
  }

  protected void login(HttpClient client, String email) throws Exception {
    login(client, email, "Demo@123");
  }

  protected void login(HttpClient client, String email, String password) throws Exception {
    var token = csrf(client);
    var response =
        http(
            client,
            "POST",
            "/api/v1/auth/login",
            Db.map("email", email, "password", password),
            token);
    assertEquals(200, response.statusCode(), response.body());
  }

  protected ResourceVersionRef ref(String type, long id) {
    var r = db.row("select * from " + ResourceAllocationService.table(type) + " where id=?", id);
    return new ResourceVersionRef(
        type, id, Db.id(r, "resource_version"), Db.id(r, "allocation_version"));
  }
}
