package com.room209.semh.domain.repository;

import com.room209.semh.domain.entity.UserSession;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.OffsetDateTime;

public interface UserSessionRepository extends JpaRepository<UserSession, String> {

    @Modifying
    @Query("""
        UPDATE UserSession s
        SET s.revoked = true, s.revokedAt = :now
        WHERE s.user.id = :userId AND s.revoked = false
    """)
    int revokeAllActiveSessionsByUserId(@Param("userId") Long userId, @Param("now") OffsetDateTime now);
}