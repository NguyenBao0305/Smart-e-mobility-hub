package com.room209.semh.service;

import com.room209.semh.common.*;
import com.room209.semh.domain.entity.AuditLog;
import com.room209.semh.domain.entity.User;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.support.*;

@Service
public class AuditService {
  private final Db db;
  private final Json json;
  private final Clock clock;
  @PersistenceContext private EntityManager entities;

  public AuditService(Db db, Json json, Clock clock) {
    this.db = db;
    this.json = json;
    this.clock = clock;
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public void record(
      Long actor,
      String action,
      String uc,
      String type,
      Object id,
      String reason,
      Object before,
      Object after) {
    db.jdbc.update(
        "insert into"
            + " audit_logs(actor_user_id,action_type,use_case_code,target_type,target_id,reason,old_value_json,new_value_json,created_at)"
            + " values (?,?,?,?,?,?,?::jsonb,?::jsonb,?)",
        actor,
        action,
        uc,
        type,
        id.toString(),
        reason,
        before == null ? null : json.sanitized(before),
        after == null ? null : json.sanitized(after),
        OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS));
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public AuditLog recordAudit(
      User actor,
      String uc,
      String action,
      String type,
      String id,
      String reason,
      Object before,
      Object after) {
    entities.flush();
    record(actor == null ? null : actor.getId(), action, uc, type, id, reason, before, after);
    long logId =
        db.jdbc.queryForObject(
            "select currval(pg_get_serial_sequence('audit_logs','id'))", Long.class);
    return entities.find(AuditLog.class, logId);
  }

  @Transactional(readOnly = true)
  public <T> Optional<T> findIdempotentResult(
      Long actor, String action, String key, Object payload, Class<T> type) {
    if (key == null || key.isBlank()) return Optional.empty();
    var rows =
        db.rows(
            "select * from processed_commands where actor_user_id=? and action_type=? and"
                + " command_id=?",
            actor,
            action,
            key);
    if (rows.isEmpty()) return Optional.empty();
    Db.check(
        payloadHash(payload).equals(rows.getFirst().get("payload_hash")),
        "COMMAND_REUSED",
        "commandId đã dùng với dữ liệu khác");
    return Optional.ofNullable(json.read(rows.getFirst().get("response_json").toString(), type));
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public void saveIdempotentResult(
      User actor, String action, String key, Object payload, int httpStatus, Object response) {
    if (key == null || key.isBlank()) return;
    entities.flush();
    String hash = payloadHash(payload);
    int inserted =
        db.jdbc.update(
            "insert into"
                + " processed_commands(actor_user_id,action_type,command_id,payload_hash,http_status,response_json)"
                + " values(?,?,?,?,?,?::jsonb) on conflict do nothing",
            actor.getId(),
            action,
            key,
            hash,
            httpStatus,
            json.sanitized(response));
    if (inserted == 0)
      Db.check(
          hash.equals(
              db.row(
                      "select payload_hash from processed_commands where actor_user_id=? and"
                          + " action_type=? and command_id=?",
                      actor.getId(),
                      action,
                      key)
                  .get("payload_hash")),
          "COMMAND_REUSED",
          "commandId đã dùng với dữ liệu khác");
  }

  private String payloadHash(Object value) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256")
                  .digest(json.canonical(value).getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  public void notifyAfterCommit(String type, Object id) {
    Runnable emit =
        () ->
            org.slf4j.LoggerFactory.getLogger(getClass())
                .info("{} committed, id={}; available through OCC polling", type, id);
    if (TransactionSynchronizationManager.isSynchronizationActive())
      TransactionSynchronizationManager.registerSynchronization(
          new TransactionSynchronization() {
            public void afterCommit() {
              emit.run();
            }
          });
    else emit.run();
  }
}
