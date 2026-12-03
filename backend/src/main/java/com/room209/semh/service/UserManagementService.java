package com.room209.semh.service;

import com.room209.semh.common.enums.*;
import com.room209.semh.domain.entity.User;
import com.room209.semh.domain.repository.*;
import jakarta.validation.constraints.*;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class UserManagementService {
    private final UserRepository users;private final UserSessionRepository sessions;private final TripRepository trips;private final ChargingSessionRepository charging;
    private final PasswordEncoder encoder;private final AuditService audit;private final JdbcTemplate jdbc;
    public UserManagementService(UserRepository users,UserSessionRepository sessions,TripRepository trips,ChargingSessionRepository charging,PasswordEncoder encoder,AuditService audit,JdbcTemplate jdbc){this.users=users;this.sessions=sessions;this.trips=trips;this.charging=charging;this.encoder=encoder;this.audit=audit;this.jdbc=jdbc;}
    public record View(Long id,String email,String fullName,String phoneNumber,String role,String status,Long version,boolean hasActiveTransactions) {}
    public record Page(List<View> items,int page,int size,long totalElements,int totalPages) {}
    public record Create(@NotBlank @Email @Size(max=150)String email,@NotBlank @Size(min=8,max=72)String password,
        @NotBlank @Size(max=100)String fullName,@Size(max=20)String phoneNumber,@NotNull UserRole role) {}
    public record Update(@NotNull UserRole role,@NotNull UserStatus status,@NotNull Long expectedVersion,boolean confirmActiveTransactions) {}
    private User actor(String email){return users.findByEmailIgnoreCase(email).orElseThrow(()->new ResponseStatusException(HttpStatus.UNAUTHORIZED));}
    private boolean active(User u){return trips.existsByUserIdAndStatus(u.getId(),TripStatus.Active)||charging.existsByUserIdAndStatusIn(u.getId(),List.of(ChargingSessionStatus.Active,ChargingSessionStatus.Paused));}
    private View view(User u){return new View(u.getId(),u.getEmail(),u.getFullName(),u.getPhoneNumber(),u.getRole().name(),u.getStatus().name(),u.getVersion(),active(u));}
    @Transactional(readOnly=true) public Page list(String keyword,int page,int size){if(page<0||size<1||size>100)throw new ResponseStatusException(HttpStatus.BAD_REQUEST);var all=keyword==null||keyword.isBlank()?users.findAll():users.searchByKeyword(keyword.strip());int from=(int)Math.min((long)page*size,all.size()),to=Math.min(from+size,all.size());return new Page(all.subList(from,to).stream().map(this::view).toList(),page,size,all.size(),(all.size()+size-1)/size);}
    @Transactional public View create(String email,Create p){if(p.password().getBytes(java.nio.charset.StandardCharsets.UTF_8).length>72)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Mật khẩu vượt giới hạn 72 byte.");String target=p.email().strip().toLowerCase(Locale.ROOT);if(users.existsByEmailIgnoreCase(target))throw new ResponseStatusException(HttpStatus.CONFLICT,"Email đã tồn tại.");var user=new User();user.setEmail(target);user.setFullName(p.fullName().strip());user.setPhoneNumber(p.phoneNumber());user.setRole(p.role());user.setPasswordHash(encoder.encode(p.password()));var saved=users.saveAndFlush(user);var result=view(saved);audit.recordAudit(actor(email),"UC26","CREATE_USER","User",String.valueOf(saved.getId()),null,null,result);return result;}
    @Transactional public View update(String email,Long id,Update p){
        jdbc.execute((ConnectionCallback<Void>) con->{try(var ps=con.prepareStatement("select pg_advisory_xact_lock(?)")){ps.setLong(1,-123456789L);ps.execute();}return null;});
        var admin=actor(email);var target=users.findById(id).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
        if(!target.getVersion().equals(p.expectedVersion()))throw new ResponseStatusException(HttpStatus.CONFLICT,"Tài khoản đã thay đổi.");
        if(target.getId().equals(admin.getId())&&(p.status()!=UserStatus.Active||p.role()!=UserRole.Admin))throw new ResponseStatusException(HttpStatus.CONFLICT,"Không thể tự khóa hoặc tự bỏ quyền Admin.");
        if(target.getRole()==UserRole.Admin&&target.getStatus()==UserStatus.Active&&(p.role()!=UserRole.Admin||p.status()!=UserStatus.Active)&&users.countByRoleAndStatus(UserRole.Admin,UserStatus.Active)<=1)throw new ResponseStatusException(HttpStatus.CONFLICT,"Cần giữ ít nhất một Admin hoạt động.");
        if(p.status()==UserStatus.Inactive&&target.getStatus()==UserStatus.Active&&active(target)&&!p.confirmActiveTransactions())throw new ResponseStatusException(HttpStatus.CONFLICT,"Tài khoản có chuyến đi hoặc phiên sạc đang hoạt động; cần xác nhận.");
        var old=view(target);boolean revoke=p.status()!=target.getStatus()||p.role()!=target.getRole();target.setRole(p.role());target.setStatus(p.status());var saved=users.saveAndFlush(target);if(revoke)sessions.revokeAllActiveSessionsByUserId(id,OffsetDateTime.now());var result=view(saved);audit.recordAudit(admin,"UC26","UPDATE_USER","User",String.valueOf(id),null,old,result);return result;
    }
}
