package com.backendev.userservice.repository;

import com.backendev.userservice.entity.RefreshToken;
import com.backendev.userservice.entity.Users;
import org.springframework.data.jpa.repository.JpaRepository;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.List;
import java.util.Optional;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, Long> {

    Optional<RefreshToken> findByTokenHash(String tokenHash);

    @Query("select r.user.id from RefreshToken r where r.tokenHash = :hash")
    Optional<Long> findUserIdByTokenHash(@Param("hash") String hash);

    List<RefreshToken> findAllBySessionIdAndRevokedFalse(String sessionId);

    List<RefreshToken> findAllByUserAndRevokedFalse(Users user);
}