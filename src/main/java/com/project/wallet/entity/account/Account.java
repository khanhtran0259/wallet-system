package com.project.wallet.entity.account;

import com.project.wallet.enums.AccountStatus;
import com.project.wallet.enums.AccountType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "accounts")
public class Account {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "account_number", nullable = false, unique = true, columnDefinition = "TEXT")
    private String accountNumber;

    @Column(name = "owner_id", nullable = false)
    private Long ownerId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, columnDefinition = "TEXT")
    private AccountType type = AccountType.WALLET;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String currency = "VND";

    @Column(nullable = false)
    private long balance = 0L;

    @Column(name = "allow_negative", nullable = false)
    private boolean allowNegative = false;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, columnDefinition = "TEXT")
    private AccountStatus status = AccountStatus.ACTIVE;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    public static Account newWallet(Long ownerId, String accountNumber) {
        Account account = new Account();
        account.ownerId = ownerId;
        account.accountNumber = accountNumber;
        account.type = AccountType.WALLET;
        account.currency = "VND";
        account.balance = 0L;
        account.allowNegative = false;
        account.status = AccountStatus.ACTIVE;
        return account;
    }

    @PrePersist
    void prePersist() {
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof Account other)) {
            return false;
        }
        return id != null && id.equals(other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
