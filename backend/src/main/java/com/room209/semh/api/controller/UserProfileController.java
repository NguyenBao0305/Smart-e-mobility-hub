package com.room209.semh.api.controller;

import com.room209.semh.common.enums.UserRole;
import com.room209.semh.common.enums.UserStatus;
import com.room209.semh.domain.entity.User;
import com.room209.semh.domain.repository.UserRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1")
public class UserProfileController {
    private final UserRepository users;
    private final PasswordEncoder encoder;
    public UserProfileController(UserRepository users, PasswordEncoder encoder) { this.users=users; this.encoder=encoder; }
    public record Register(@NotBlank @Email @Size(max=150) String email, @NotBlank @Size(min=8,max=72) String password,
        @NotBlank String confirmPassword, @NotBlank @Size(max=100) String fullName,
        @Size(max=20) String phoneNumber, @Size(max=20) String studentCode, String role) {}
    public record Update(@NotBlank @Size(max=100) String fullName, @Size(max=20) String phoneNumber, @NotNull Long expectedVersion) {}

    @PostMapping("/auth/register") @ResponseStatus(HttpStatus.CREATED) @Transactional
    public Map<String,Object> register(@Valid @RequestBody Register p) {
        if(p.password().getBytes(StandardCharsets.UTF_8).length>72 || !p.password().equals(p.confirmPassword()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Mật khẩu không hợp lệ hoặc xác nhận không khớp.");
        String email=p.email().strip().toLowerCase(Locale.ROOT);
        if(users.existsByEmailIgnoreCase(email)) throw new ResponseStatusException(HttpStatus.CONFLICT,"Email đã được sử dụng.");

        UserRole targetRole = UserRole.Student;
        if (p.role() != null && !p.role().isBlank()) {
            String reqRole = p.role().strip();
            if ("Operator".equalsIgnoreCase(reqRole) || "Admin".equalsIgnoreCase(reqRole)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Không được phép tự đăng ký quyền quản trị hoặc điều hành.");
            }
            if ("PrivateEVOwner".equalsIgnoreCase(reqRole)) {
                targetRole = UserRole.PrivateEVOwner;
            }
        }

        String phone = p.phoneNumber() != null && !p.phoneNumber().isBlank() ? p.phoneNumber().strip() : null;
        if (phone != null && !phone.matches("^0\\d{9}$")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Số điện thoại phải gồm đúng 10 chữ số bắt đầu bằng số 0.");
        }

        var u=new User();
        u.setEmail(email);
        u.setPasswordHash(encoder.encode(p.password()));
        u.setFullName(p.fullName().strip());
        if (p.studentCode() != null && !p.studentCode().isBlank()) {
            u.setStudentCode(p.studentCode().strip());
        }
        u.setPhoneNumber(phone);
        u.setRole(targetRole);
        u.setStatus(UserStatus.Active);
        try { return view(users.saveAndFlush(u)); } catch(DataIntegrityViolationException e) { throw new ResponseStatusException(HttpStatus.CONFLICT,"Tài khoản hoặc thông tin sinh viên đã tồn tại."); }
    }
    @GetMapping("/users/me") @Transactional(readOnly=true)
    public Map<String,Object> me(Authentication a) { return view(user(a)); }
    @PutMapping("/users/me") @Transactional
    public Map<String,Object> update(Authentication a,@Valid @RequestBody Update p) {
        var u=user(a); if(!u.getVersion().equals(p.expectedVersion())) throw new ResponseStatusException(HttpStatus.CONFLICT,"Hồ sơ đã thay đổi, hãy tải lại.");
        String phone = p.phoneNumber() != null && !p.phoneNumber().isBlank() ? p.phoneNumber().strip() : null;
        if (phone != null && !phone.matches("^0\\d{9}$")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Số điện thoại phải gồm đúng 10 chữ số bắt đầu bằng số 0.");
        }
        u.setFullName(p.fullName().strip()); u.setPhoneNumber(phone); return view(users.saveAndFlush(u));
    }
    private User user(Authentication a) { return users.findByEmailIgnoreCase(a.getName()).filter(u->u.getStatus()==UserStatus.Active).orElseThrow(()->new ResponseStatusException(HttpStatus.UNAUTHORIZED)); }
    private Map<String,Object> view(User u) { var v=new LinkedHashMap<String,Object>(); v.put("id",u.getId());v.put("email",u.getEmail());v.put("fullName",u.getFullName());v.put("phoneNumber",u.getPhoneNumber());v.put("studentCode",u.getStudentCode());v.put("role",u.getRole().name());v.put("version",u.getVersion());return v; }
}
