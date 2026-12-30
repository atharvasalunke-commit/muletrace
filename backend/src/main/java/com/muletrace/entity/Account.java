package com.muletrace.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;

@Entity
@Table(name = "accounts")
public class Account {

    @Id
    private Long id;

    @Column(name = "holder_name")
    private String holderName;

    private BigDecimal balance;

    @Column(name = "held_amount")
    private BigDecimal heldAmount;

    @Enumerated(EnumType.STRING)
    private AccountStatus status;

    protected Account() {
    }

    /** A frozen account can send nothing; others can send what is not on hold. */
    public boolean canSpend(BigDecimal amount) {
        return status == AccountStatus.ACTIVE && balance.subtract(heldAmount).compareTo(amount) >= 0;
    }

    public void debit(BigDecimal amount) {
        balance = balance.subtract(amount);
    }

    public void credit(BigDecimal amount) {
        balance = balance.add(amount);
    }

    public void freeze() {
        status = AccountStatus.FROZEN;
    }

    public void unfreeze() {
        status = AccountStatus.ACTIVE;
    }

    /** Never more than the account actually has. */
    public void hold(BigDecimal amount) {
        heldAmount = amount.min(balance);
    }

    public AccountStatus getStatus() {
        return status;
    }

    public BigDecimal getHeldAmount() {
        return heldAmount;
    }

    public Long getId() {
        return id;
    }

    public String getHolderName() {
        return holderName;
    }

    public BigDecimal getBalance() {
        return balance;
    }
}
