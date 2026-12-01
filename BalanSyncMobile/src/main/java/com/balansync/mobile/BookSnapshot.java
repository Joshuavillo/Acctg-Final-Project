package com.balansync.mobile;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Read-only data for the mobile screens; contains no JavaFX or database dependencies. */
public record BookSnapshot(String displayName, List<Entry> entries, List<Account> accounts) {
    public BookSnapshot { entries = List.copyOf(entries); accounts = List.copyOf(accounts); }
    public BookSnapshot(String displayName, List<Entry> entries) { this(displayName, entries, List.of()); }

    public record Account(String number, String name, String type, String normalBalance, boolean active) {
        @Override public String toString() { return number + " · " + name; }
    }

    public BigDecimal debitNet(String account) {
        return entries.stream().map(e -> (account.equals(e.debitAccount()) ? e.amount() : BigDecimal.ZERO)
                .subtract(account.equals(e.creditAccount()) ? e.amount() : BigDecimal.ZERO))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public BigDecimal normalBalance(Account account) {
        BigDecimal net = debitNet(account.name());
        return "Credit".equals(account.normalBalance()) ? net.negate() : net;
    }

    public BigDecimal typeBalance(String type) {
        return accounts.stream().filter(a -> type.equals(a.type())).map(a -> {
                    BigDecimal debit = debitNet(a.name());
                    return List.of("Liability", "Equity", "Revenue").contains(type) ? debit.negate() : debit;
                })
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public record Entry(String number, LocalDate date, String description,
                        String debitAccount, String creditAccount, BigDecimal amount) { }

    public BigDecimal totalDebits() {
        return entries.stream().map(Entry::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public BigDecimal totalCredits() { return totalDebits(); }

    public BigDecimal cashBalance() {
        return entries.stream().map(entry -> "Cash".equals(entry.debitAccount()) ? entry.amount()
                : "Cash".equals(entry.creditAccount()) ? entry.amount().negate() : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}

