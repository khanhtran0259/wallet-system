package com.project.wallet.repository.user;

import com.project.wallet.entity.user.User;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByPhone(String phone);

    @Transactional
    @Modifying
    @Query("UPDATE User u SET u.verifiedAt = :now WHERE u.id = :id AND u.verifiedAt IS NULL")
    int markVerified(@Param("id") long id, @Param("now") Instant now);
}
