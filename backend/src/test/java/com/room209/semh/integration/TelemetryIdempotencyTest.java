package com.room209.semh.integration;

import static com.room209.semh.common.Db.map;
import static org.junit.jupiter.api.Assertions.*;

import com.room209.semh.api.dto.telemetry.TelemetryRequest;
import com.room209.semh.api.dto.telemetry.TelemetryResponse;
import com.room209.semh.common.enums.TelemetryDeviceType;
import com.room209.semh.common.enums.TelemetryProcessingStatus;
import com.room209.semh.common.enums.TelemetrySource;
import com.room209.semh.common.exception.BusinessException;
import com.room209.semh.service.TelemetryService;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

class TelemetryIdempotencyTest extends PostgresIntegrationTestSupport {

  @Autowired private TelemetryService telemetry;

  @Test
  @SuppressWarnings("unchecked")
  void concurrentSameEventIdYieldsOneAppliedAndOneDuplicateWithoutDoubleStateUpdate()
      throws Exception {
    clock.advance(1);
    OffsetDateTime ts = OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
    String eventId = "evt-concurrent-same-1";
    var request =
        new TelemetryRequest(
            eventId,
            TelemetryDeviceType.VEHICLE,
            "E-025",
            "BATTERY_UPDATE",
            ts,
            map("batteryLevel", 44),
            TelemetrySource.IOT);

    var barrier = new CyclicBarrier(2);
    try (var pool = Executors.newFixedThreadPool(2)) {
      Callable<Map<String, Object>> task =
          () -> {
            barrier.await();
            return (Map<String, Object>) telemetry.process(2L, request);
          };
      var f1 = pool.submit(task);
      var f2 = pool.submit(task);

      var r1 = f1.get();
      var r2 = f2.get();
      List<String> statuses =
          List.of(r1.get("processingStatus").toString(), r2.get("processingStatus").toString());
      assertTrue(statuses.contains("APPLIED"), "Expected one APPLIED: " + statuses);
      assertTrue(statuses.contains("IGNORED_DUPLICATE"), "Expected one IGNORED_DUPLICATE: " + statuses);
    }

    assertEquals(1, db.count("select count(*) from telemetry_events where event_id=?", eventId));
    assertEquals(
        "APPLIED",
        db.row("select processing_status from telemetry_events where event_id=?", eventId)
            .get("processing_status"));
    assertEquals(
        1,
        db.count("select count(*) from audit_logs where action_type='TELEMETRY_APPLIED'"));
    assertEquals(
        44,
        ((Number) db.row("select battery_level from vehicles where id=2").get("battery_level"))
            .intValue());
  }

  @Test
  void concurrentSameEventIdViaProcessEventAdapterYieldsOneAppliedAndOneDuplicate()
      throws Exception {
    clock.advance(1);
    OffsetDateTime ts = OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
    String eventId = "evt-concurrent-adapter-1";
    var request =
        new TelemetryRequest(
            eventId,
            TelemetryDeviceType.VEHICLE,
            "E-027",
            "BATTERY_UPDATE",
            TelemetrySource.IOT,
            ts,
            51,
            null,
            null,
            null,
            null,
            null,
            null,
            null);

    var barrier = new CyclicBarrier(2);
    try (var pool = Executors.newFixedThreadPool(2)) {
      Callable<TelemetryResponse> task =
          () -> {
            barrier.await();
            return telemetry.processEvent(request);
          };
      var f1 = pool.submit(task);
      var f2 = pool.submit(task);

      var r1 = f1.get();
      var r2 = f2.get();
      List<TelemetryProcessingStatus> statuses = List.of(r1.processingStatus(), r2.processingStatus());
      assertTrue(statuses.contains(TelemetryProcessingStatus.APPLIED));
      assertTrue(statuses.contains(TelemetryProcessingStatus.IGNORED_DUPLICATE));
    }

    assertEquals(1, db.count("select count(*) from telemetry_events where event_id=?", eventId));
    assertEquals(
        51,
        ((Number) db.row("select battery_level from vehicles where id=3").get("battery_level"))
            .intValue());
  }

  @Test
  void concurrentSameEventIdWithDifferentPayloadRejectsSecondCaller() throws Exception {
    clock.advance(1);
    OffsetDateTime ts = OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
    String eventId = "evt-concurrent-conflict-1";
    var reqA =
        new TelemetryRequest(
            eventId,
            TelemetryDeviceType.VEHICLE,
            "E-025",
            "BATTERY_UPDATE",
            ts,
            map("batteryLevel", 61),
            TelemetrySource.IOT);
    var reqB =
        new TelemetryRequest(
            eventId,
            TelemetryDeviceType.VEHICLE,
            "E-025",
            "BATTERY_UPDATE",
            ts,
            map("batteryLevel", 22),
            TelemetrySource.IOT);

    var barrier = new CyclicBarrier(2);
    AtomicInteger applied = new AtomicInteger();
    AtomicInteger conflicted = new AtomicInteger();

    try (var pool = Executors.newFixedThreadPool(2)) {
      Callable<Void> taskA =
          () -> {
            barrier.await();
            try {
              telemetry.process(2L, reqA);
              applied.incrementAndGet();
            } catch (BusinessException ex) {
              assertEquals("EVENT_ID_REUSED", ex.code());
              conflicted.incrementAndGet();
            }
            return null;
          };
      Callable<Void> taskB =
          () -> {
            barrier.await();
            try {
              telemetry.process(2L, reqB);
              applied.incrementAndGet();
            } catch (BusinessException ex) {
              assertEquals("EVENT_ID_REUSED", ex.code());
              conflicted.incrementAndGet();
            }
            return null;
          };
      var f1 = pool.submit(taskA);
      var f2 = pool.submit(taskB);
      f1.get();
      f2.get();
    }

    assertEquals(1, applied.get());
    assertEquals(1, conflicted.get());
    assertEquals(1, db.count("select count(*) from telemetry_events where event_id=?", eventId));
  }

  @Test
  void transactionRollbackDoesNotPersistTelemetryOrPublishAfterCommitEffects() {
    clock.advance(1);
    OffsetDateTime ts = OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
    var beforeVehicle = db.row("select battery_level, last_telemetry_at, resource_version from vehicles where id=2");

    // 1. Late DB failure during audit_logs insert rolls back vehicle update and telemetry_events insert
    db.jdbc.execute(
        "create function reject_telemetry_audit() returns trigger language plpgsql as $$ begin"
            + " if new.action_type='TELEMETRY_APPLIED' then raise exception 'forced rollback'; end if;"
            + " return new; end $$");
    db.jdbc.execute(
        "create trigger fail_telemetry_audit before insert on audit_logs for each row execute"
            + " function reject_telemetry_audit()");
    try {
      AtomicBoolean afterCommitFired = new AtomicBoolean(false);
      AtomicInteger completionStatus = new AtomicInteger(-1);

      assertThrows(
          DataAccessException.class,
          () ->
              new TransactionTemplate(manager)
                  .executeWithoutResult(
                      status -> {
                        TransactionSynchronizationManager.registerSynchronization(
                            new TransactionSynchronization() {
                              @Override
                              public void afterCommit() {
                                afterCommitFired.set(true);
                              }

                              @Override
                              public void afterCompletion(int st) {
                                completionStatus.set(st);
                              }
                            });
                        telemetry.process(
                            2L,
                            new TelemetryRequest(
                                "evt-rollback-trigger",
                                TelemetryDeviceType.VEHICLE,
                                "E-025",
                                "BATTERY_UPDATE",
                                ts,
                                map("batteryLevel", 19),
                                TelemetrySource.IOT));
                      }));

      assertFalse(afterCommitFired.get(), "afterCommit must not fire when transaction rolls back");
      assertEquals(TransactionSynchronization.STATUS_ROLLED_BACK, completionStatus.get());
      assertEquals(0, db.count("select count(*) from telemetry_events where event_id='evt-rollback-trigger'"));
      assertEquals(0, db.count("select count(*) from audit_logs where action_type='TELEMETRY_APPLIED'"));
      assertEquals(
          beforeVehicle,
          db.row("select battery_level, last_telemetry_at, resource_version from vehicles where id=2"));
    } finally {
      db.jdbc.execute("drop trigger if exists fail_telemetry_audit on audit_logs");
      db.jdbc.execute("drop function if exists reject_telemetry_audit()");
    }

    // 2. Explicit transaction rollback prevents telemetry persistence and post-commit hook
    AtomicBoolean secondAfterCommit = new AtomicBoolean(false);
    new TransactionTemplate(manager)
        .executeWithoutResult(
            status -> {
              TransactionSynchronizationManager.registerSynchronization(
                  new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                      secondAfterCommit.set(true);
                    }
                  });
              telemetry.process(
                  2L,
                  new TelemetryRequest(
                      "evt-rollback-explicit",
                      TelemetryDeviceType.VEHICLE,
                      "E-025",
                      "BATTERY_UPDATE",
                      ts,
                      map("batteryLevel", 15),
                      TelemetrySource.IOT));
              status.setRollbackOnly();
            });

    assertFalse(secondAfterCommit.get(), "Post-commit side effects must not fire on rollbackOnly");
    assertEquals(0, db.count("select count(*) from telemetry_events where event_id='evt-rollback-explicit'"));
    assertEquals(
        beforeVehicle,
        db.row("select battery_level, last_telemetry_at, resource_version from vehicles where id=2"));
  }
}
