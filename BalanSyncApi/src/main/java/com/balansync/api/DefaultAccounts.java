package com.balansync.api;
import java.util.List;
import com.balansync.api.Models.Account;
final class DefaultAccounts {
    static List<Account> values() {
        return List.of(new Account("1000", "Cash", "Asset", "Current Asset", "Debit", true),
            new Account("1100", "Accounts Receivable", "Asset", "Current Asset", "Debit", true),
            new Account("1200", "Supplies", "Asset", "Current Asset", "Debit", true),
            new Account("1300", "Prepaid Insurance", "Asset", "Current Asset", "Debit", true),
            new Account("1500", "Equipment", "Asset", "Non-Current Asset", "Debit", true),
            new Account("1590", "Accumulated Depreciation", "Asset", "Non-Current Asset", "Credit", true),
            new Account("2000", "Accounts Payable", "Liability", "Current Liability", "Credit", true),
            new Account("2100", "Salaries Payable", "Liability", "Current Liability", "Credit", true),
            new Account("2200", "Unearned Revenue", "Liability", "Current Liability", "Credit", true),
            new Account("3000", "Owner's Capital", "Equity", "Owner's Equity", "Credit", true),
            new Account("3100", "Owner's Drawings", "Equity", "Owner's Drawings", "Debit", true),
            new Account("4000", "Service Revenue", "Revenue", "Operating Revenue", "Credit", true),
            new Account("5000", "Expense", "Expense", "Operating Expense", "Debit", true),
            new Account("5100", "Supplies Expense", "Expense", "Operating Expense", "Debit", true),
            new Account("5200", "Depreciation Expense", "Expense", "Operating Expense", "Debit", true),
            new Account("5300", "Salaries Expense", "Expense", "Operating Expense", "Debit", true),
            new Account("5400", "Insurance Expense", "Expense", "Operating Expense", "Debit", true));
    }
}
