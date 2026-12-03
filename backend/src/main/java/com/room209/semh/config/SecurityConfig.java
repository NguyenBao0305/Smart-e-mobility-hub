
package com.room209.semh.config;

import com.room209.semh.common.*;
import com.room209.semh.security.CurrentUser.Actor;
import java.time.*;
import java.util.*;
import org.springframework.context.annotation.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.*;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.csrf.*;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
@org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity
public class SecurityConfig {
    @Bean
    public BCryptPasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

  @Bean
  public SecurityFilterChain security(HttpSecurity http, Db db, Json json, Clock clock)
      throws Exception {
    var csrf = new HttpSessionCsrfTokenRepository();
    http.csrf(c ->
        c.csrfTokenRepository(csrf)
            .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler()));
    http.authorizeHttpRequests(a ->
        a.requestMatchers(
                "/api/v1/auth/csrf",
                "/api/v1/auth/login",
                "/api/v1/auth/register",
                "/actuator/health")
            .permitAll()
            .requestMatchers(org.springframework.http.HttpMethod.GET, "/api/v1/iot-monitor/**")
            .permitAll()
            .requestMatchers("/api/v1/occ/**")
            .hasRole("Operator")
            .requestMatchers("/api/v1/demo/verify")
            .hasAnyRole("Operator", "Admin")
            .requestMatchers("/api/v1/demo/**")
            .hasRole("Operator")
            .requestMatchers("/api/v1/admin/**")
            .hasRole("Admin")
            .anyRequest()
            .authenticated());
    http.exceptionHandling(e ->
        e.authenticationEntryPoint(
                (r, s, x) -> write(s, json, 401, "SESSION_REQUIRED", r.getRequestURI()))
            .accessDeniedHandler((r, s, x) ->
                write(
                    s,
                    json,
                    403,
                    x instanceof org.springframework.security.web.csrf.CsrfException
                        ? "CSRF_INVALID"
                        : "FORBIDDEN",
                    r.getRequestURI())));
    http.formLogin(f -> f.disable()).httpBasic(b -> b.disable()).logout(l -> l.disable());
    http.addFilterBefore(
        new OncePerRequestFilter() {
          protected void doFilterInternal(
              jakarta.servlet.http.HttpServletRequest r,
              jakarta.servlet.http.HttpServletResponse s,
              jakarta.servlet.FilterChain chain)
              throws java.io.IOException, jakarta.servlet.ServletException {
            SecurityContextHolder.getContext().setAuthentication(null);
            var session = r.getSession(false);
            if (session != null) {
              var rows =
                  db.rows(
                      "select u.id,u.role,u.full_name,u.email from user_sessions s join users u on"
                          + " u.id=s.user_id where s.session_id=? and not s.revoked and"
                          + " s.expires_at>? and u.status='Active'",
                      session.getId(),
                      OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS));
              if (!rows.isEmpty()) {
                var u = rows.getFirst();
                var actor =
                    new Actor(
                        Db.id(u, "id"), u.get("role").toString(), u.get("full_name").toString(), u.get("email").toString());
                SecurityContextHolder.getContext()
                    .setAuthentication(
                        new UsernamePasswordAuthenticationToken(
                            actor,
                            null,
                            List.of(new SimpleGrantedAuthority("ROLE_" + actor.role()))));
              }
            }
            chain.doFilter(r, s);
          }
        },
        AnonymousAuthenticationFilter.class);
    return http.build();
  }

    private static void write(
            jakarta.servlet.http.HttpServletResponse response,
            Json json,
            int status,
            String code,
            String path)
            throws java.io.IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        response
                .getWriter()
                .write(
                        json.write(
                                Db.map(
                                        "code",
                                        code,
                                        "message",
                                        status == 401
                                                ? "Phiên đăng nhập không hợp lệ"
                                                : "Không có quyền hoặc CSRF không hợp lệ",
                                        "fieldErrors",
                                        Map.of(),
                                        "path",
                                        path,
                                        "timestamp",
                                        OffsetDateTime.now(),
                                        "traceId",
                                        UUID.randomUUID().toString())));
    }
}
