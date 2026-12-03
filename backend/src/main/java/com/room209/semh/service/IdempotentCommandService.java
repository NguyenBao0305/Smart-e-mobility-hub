package com.room209.semh.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.room209.semh.domain.entity.ProcessedCommand;
import com.room209.semh.domain.entity.User;
import com.room209.semh.domain.repository.ProcessedCommandRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class IdempotentCommandService {
    private final ProcessedCommandRepository commands;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    public IdempotentCommandService(ProcessedCommandRepository commands,JdbcTemplate jdbc,ObjectMapper json) { this.commands=commands;this.jdbc=jdbc;this.json=json; }
    @Transactional(propagation=Propagation.MANDATORY)
    public <T> T execute(User actor,String action,String key,Object payload,int status,Class<T> resultType,Supplier<T> operation) {
        jdbc.execute((ConnectionCallback<Void>) con->{try(var ps=con.prepareStatement("select pg_advisory_xact_lock(?)")){ps.setLong(1,actor.getId());ps.execute();}return null;});
        try {
            String fingerprint=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(payload)));
            var old=commands.findByActorUserIdAndActionTypeAndCommandId(actor.getId(),action,key);
            if(old.isPresent()) {
                if(!old.get().getPayloadHash().equals(fingerprint))throw new ResponseStatusException(HttpStatus.CONFLICT,"Mã yêu cầu đã được dùng cho dữ liệu khác.");
                return json.readValue(old.get().getResponseJson(),resultType);
            }
            var result=operation.get(); var entry=new ProcessedCommand(); entry.setActorUser(actor); entry.setActionType(action);
            entry.setCommandId(key); entry.setPayloadHash(fingerprint); entry.setHttpStatus(status); entry.setResponseJson(json.writeValueAsString(result));
            commands.saveAndFlush(entry); return result;
        } catch(JsonProcessingException | java.security.NoSuchAlgorithmException ex) { throw new IllegalStateException("Could not store command",ex); }
    }
}
