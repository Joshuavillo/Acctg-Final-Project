package com.balansync.api;
import java.util.*;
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
            new Account("5400", "Insurance Expense", "Expense", "Operating Expense", "Debit", true),
            // Additional reference accounts retain the supplied numbers. Contra assets
            // use the Asset type with a credit normal balance for existing reports/clients.
            new Account("103", "Allowance for Doubtful Accounts", "Asset", "Current Asset", "Credit", true),
            new Account("106", "Prepaid Rent", "Asset", "Current Asset", "Debit", true),
            new Account("152", "Accumulated Depreciation – Equipment", "Asset", "Non-Current Asset", "Credit", true),
            new Account("153", "Furniture", "Asset", "Non-Current Asset", "Debit", true),
            new Account("154", "Accumulated Depreciation – Furniture", "Asset", "Non-Current Asset", "Credit", true),
            new Account("155", "Vehicles", "Asset", "Non-Current Asset", "Debit", true),
            new Account("156", "Accumulated Depreciation – Vehicles", "Asset", "Non-Current Asset", "Credit", true),
            new Account("203", "Notes Payable", "Liability", "Current Liability", "Credit", true),
            new Account("205", "Interest Payable", "Liability", "Current Liability", "Credit", true),
            new Account("206", "Utilities Payable", "Liability", "Current Liability", "Credit", true),
            new Account("501", "Advertising Expense", "Expense", "Operating Expense", "Debit", true),
            new Account("502", "Utilities Expense", "Expense", "Operating Expense", "Debit", true),
            new Account("504", "Maintenance Expense", "Expense", "Operating Expense", "Debit", true),
            new Account("505", "Professional Fees Expense", "Expense", "Operating Expense", "Debit", true),
            new Account("506", "Repairs Expense", "Expense", "Operating Expense", "Debit", true),
            new Account("507", "Rent Expense", "Expense", "Operating Expense", "Debit", true),
            new Account("508", "Interest Expense", "Expense", "Other Expense", "Debit", true),
            new Account("512", "Bad Debts Expense", "Expense", "Operating Expense", "Debit", true));
    }

    // Match numbers or titles without changing the saved account or its postings.
    static List<Account> missingFrom(List<Account> existing) {
        Set<String> numbers = new HashSet<>(), names = new HashSet<>();
        for (Account account : existing) {
            numbers.add(accountKey(account.number()));
            names.add(accountKey(account.name()));
        }
        return values().stream().filter(account -> !numbers.contains(accountKey(account.number()))
                && !names.contains(accountKey(account.name()))).toList();
    }

    private static String accountKey(String value) {
        return java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT)
                .replace('\u2018', '\'').replace('\u2019', '\'')
                .replaceAll("[\\p{Pd}\\u2212]", "-")
                .replaceAll("(?U)\\s+", " ").trim()
                .replaceAll(" *- *", "-");
    }
}
