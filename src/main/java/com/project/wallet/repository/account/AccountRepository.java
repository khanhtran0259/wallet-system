package com.project.wallet.repository.account;

import com.project.wallet.entity.account.Account;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AccountRepository extends JpaRepository<Account, Long> {

    List<Account> findByOwnerIdOrderByIdAsc(Long ownerId);

    boolean existsByAccountNumber(String accountNumber);
}
