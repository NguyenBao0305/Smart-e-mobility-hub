package com.room209.semh.service;

import static com.room209.semh.common.Db.*;

import com.room209.semh.common.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

/** A unique command row is inserted and completed in the caller's transaction. */
@Service
public class CommandService {
  private final Db db;
  private final Json json;

  public CommandService(Db db, Json json) {
    this.db = db;
    this.json = json;
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public Object execute(
      long actor, String action, String key, Object request, Supplier<Object> work) {
    var user = db.row("select role,status from users where id=? for share", actor);
    if (!user.get("status").equals("Active"))
      throw new com.room209.semh.common.exception.BusinessException(
          401, "USER_INACTIVE", "Tài khoản đã ngừng hoạt động");
    String role = String.valueOf(user.get("role"));
    if (action.equals("DEMO_VERIFY")) {
      if (!"Operator".equals(role) && !"Admin".equals(role))
        throw new com.room209.semh.common.exception.BusinessException(
            403, "FORBIDDEN", "Chỉ Operator hoặc Admin được xác minh thiết bị");
    } else if (!action.equals("CHARGING_REQUEST")
        && !action.equals("CHARGING_SCHEDULE")
        && !action.equals("CHARGING_CANCEL")
        && !action.equals("CHARGING_CHECKIN")
        && !"Operator".equals(role))
      throw new com.room209.semh.common.exception.BusinessException(
          403, "OPERATOR_REQUIRED", "Chỉ Operator");
    check(
        key != null && !key.isBlank() && key.length() <= 80,
        "INVALID_COMMAND_ID",
        "commandId phải có 1–80 ký tự");
    String hash;
    try {
      hash =
          HexFormat.of()
              .formatHex(
                  MessageDigest.getInstance("SHA-256")
                      .digest(json.canonical(request).getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
    int created =
        db.jdbc.update(
            "insert into"
                + " processed_commands(actor_user_id,action_type,command_id,payload_hash,http_status,response_json)"
                + " values (?,?,?,?,200,'null'::jsonb) on conflict do nothing",
            actor,
            action,
            key,
            hash);
    if (created == 0) {
      var old =
          db.row(
              "select * from processed_commands where actor_user_id=? and action_type=? and"
                  + " command_id=?",
              actor,
              action,
              key);
      check(
          hash.equals(old.get("payload_hash")),
          "COMMAND_REUSED",
          "commandId đã dùng với nội dung khác");
      return json.read(old.get("response_json").toString());
    }
    Object result = work.get();
    db.jdbc.update(
        "update processed_commands set response_json=?::jsonb where actor_user_id=? and"
            + " action_type=? and command_id=?",
        json.write(result),
        actor,
        action,
        key);
    return result;
  }
}
