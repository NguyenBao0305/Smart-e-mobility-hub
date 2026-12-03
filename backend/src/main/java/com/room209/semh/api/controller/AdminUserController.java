package com.room209.semh.api.controller;
import com.room209.semh.service.UserManagementService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1/admin/users")
public class AdminUserController {
    private final UserManagementService service;
    public AdminUserController(UserManagementService service){this.service=service;}
    @GetMapping public UserManagementService.Page list(@RequestParam(required=false)String keyword,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="10")int size){return service.list(keyword,page,size);}
    @PostMapping @ResponseStatus(HttpStatus.CREATED) public UserManagementService.View create(Authentication auth,@Valid @RequestBody UserManagementService.Create p){return service.create(auth.getName(),p);}
    @PatchMapping("/{id}") public UserManagementService.View update(Authentication auth,@PathVariable Long id,@Valid @RequestBody UserManagementService.Update p){return service.update(auth.getName(),id,p);}
}
