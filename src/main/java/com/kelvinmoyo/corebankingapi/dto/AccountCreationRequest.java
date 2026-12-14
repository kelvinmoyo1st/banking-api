package com.kelvinmoyo.corebankingapi.dto;

import com.kelvinmoyo.corebankingapi.entity.AccountType;
import jakarta.validation.constraints.NotNull;

public class AccountCreationRequest {

    @NotNull(message = "Account type is required")
    private AccountType accountType;

    public AccountCreationRequest() {
    }

    public AccountType getAccountType() {
        return accountType;
    }

    public void setAccountType(AccountType accountType) {
        this.accountType = accountType;
    }
}
