package com.project.wallet.entity.user;

import com.project.wallet.enums.UserRole;
import com.project.wallet.enums.UserStatus;
import java.time.OffsetDateTime;

public record User(
    long id,
    String phone,
    String email,
    String fullName,
    String passwordHash,
    UserRole role,
    UserStatus status,
    OffsetDateTime verifiedAt) {

    public boolean verified() {
        return verifiedAt != null;
    }

    public boolean active() {
        return status == UserStatus.ACTIVE;
    }
}
