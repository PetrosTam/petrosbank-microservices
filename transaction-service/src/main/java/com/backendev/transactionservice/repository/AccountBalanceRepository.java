package com.backendev.transactionservice.repository;

import com.backendev.transactionservice.entity.AccountBalance;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

@Repository
public interface AccountBalanceRepository extends JpaRepository<AccountBalance, Long> {
    Optional<AccountBalance> findByAccountNumber(Long accountNumber);

    // PostgreSQL: safely materialize a zero row even during concurrent first deposits.
    @Modifying(flushAutomatically = true)
    @Query(value = "INSERT INTO account_balances (account_number, balance, last_updated) " +
            "VALUES (:number, 0, CURRENT_TIMESTAMP) ON CONFLICT (account_number) DO NOTHING", nativeQuery = true)
    void insertIfMissing(@Param("number") Long accountNumber);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from AccountBalance b where b.accountNumber = :number")
    Optional<AccountBalance> findForUpdate(@Param("number") Long accountNumber);
}
