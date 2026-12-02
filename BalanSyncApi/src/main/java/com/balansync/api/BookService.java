package com.balansync.api;

import static com.balansync.api.Models.*;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BookService {
    private final JdbcTemplate db;
    private final AuthService auth;
    BookService(JdbcTemplate db, AuthService auth) { this.db=db; this.auth=auth; }

    @Transactional
    public void register(Registration r) {
        if (!r.password().matches("(?s).*[A-Za-z].*") || !r.password().matches("(?s).*\\d.*"))
            throw ApiErrors.bad("Use a password with letters and numbers.");
        var hash=AuthService.hashPassword(r.password());
        db.update("INSERT INTO users(full_name,username,email,phone,password_hash,password_salt) VALUES(?,?,?,?,?,?)",
            r.fullName().trim(), r.username().trim(), r.email().trim(), r.phone().trim(), hash.hash(), hash.salt());
    }
    @Transactional
    public LoginResult login(Login r) {
        long owner=auth.login(r);
        // Authentication already locks this user for the surrounding transaction.
        return new LoginResult(auth.issue(owner), loadSession(owner));
    }
    @Transactional
    public Session session(long owner) {
        auth.lockUser(owner);
        return loadSession(owner);
    }
    private Session loadSession(long owner) {
        Map<String,String> settings=settings(owner);
        List<Account> accounts=accounts(owner,settings);
        List<Account> missing=missingDefaults(accounts);
        if (!missing.isEmpty()) {
            // One database round trip on first login; no account writes on repeat logins.
            List<Object> parameters=new ArrayList<>();
            for (Account a:missing)
                Collections.addAll(parameters,owner,a.number(),a.name(),a.type(),a.category(),a.normalBalance());
            db.update("INSERT INTO accounting_accounts(user_id,number,name,type,category,normal_balance) VALUES "
                + String.join(",",Collections.nCopies(missing.size(),"(?,?,?,?,?,?)"))
                + " ON DUPLICATE KEY UPDATE user_id=user_id",parameters.toArray());
            accounts=accounts(owner,settings);
        }
        List<Account> loadedAccounts=accounts;
        List<Entry> loadedEntries=entries(owner);
        var users=db.query("SELECT id,full_name,email,username,created_at FROM users WHERE id=?", (r,n)->
            new Session(r.getLong(1),r.getString(2),r.getString(3),r.getString(4),r.getTimestamp(5).toLocalDateTime().toLocalDate(),
                settings, loadedAccounts,loadedEntries),owner);
        if(users.isEmpty()) throw ApiErrors.unauthorized();
        return users.getFirst();
    }
    static List<Account> missingDefaults(List<Account> existing) {
        // Both number and name are unique per user. Keep renamed/reclassified accounts intact.
        return DefaultAccounts.values().stream().filter(seed -> existing.stream().noneMatch(account ->
            account.number().equalsIgnoreCase(seed.number()) || account.name().equalsIgnoreCase(seed.name()))).toList();
    }
    public Map<String,String> settings(long owner) {
        Map<String,String> values=new HashMap<>();
        db.query("SELECT setting_key,setting_value FROM user_settings WHERE user_id=?", r->{
            values.put(r.getString(1),r.getString(2));
        },owner);
        return values;
    }
    private List<Account> accounts(long owner,Map<String,String> settings) {
        return db.query("SELECT * FROM accounting_accounts WHERE user_id=? ORDER BY number", (r,n)->
            new Account(r.getString("number"),r.getString("name"),r.getString("type"),r.getString("category"),r.getString("normal_balance"),
                Boolean.parseBoolean(settings.getOrDefault("accountActive."+r.getString("number"),"true"))),owner);
    }
    public List<Account> accounts(long owner) { return accounts(owner,settings(owner)); }
    public List<Entry> entries(long owner) {
        return db.query("SELECT * FROM accounting_entries WHERE user_id=? ORDER BY entry_date,id", (r,n)->entry(r),owner);
    }
    private Entry entry(ResultSet r) throws SQLException {
        return new Entry(r.getDate("entry_date").toLocalDate(),number(r.getLong("id"),r.getBoolean("adjustment")),r.getString("description"),
            r.getString("debit_account"),r.getString("credit_account"),r.getBigDecimal("amount"));
    }
    private static String number(long id,boolean adjustment) { return String.format(Locale.ROOT,adjustment?"AJ-%05d":"JE-%05d",id); }
    private Account account(long owner,String name) {
        return accounts(owner).stream().filter(a->a.name().equals(name)).findFirst().orElseThrow(()->ApiErrors.bad("Choose an existing account."));
    }
    private void validateEntry(long owner,Entry e,Entry original) {
        if(e.debitAccount().equalsIgnoreCase(e.creditAccount())) throw ApiErrors.bad("Choose two different accounts.");
        Account debit=account(owner,e.debitAccount()),credit=account(owner,e.creditAccount());
        if(!debit.active() && (original==null || !original.debitAccount().equals(debit.name()))
            || !credit.active() && (original==null || !original.creditAccount().equals(credit.name())))
            throw ApiErrors.bad("Choose active accounts for new postings.");
    }
    @Transactional
    public List<Entry> save(long owner,List<Entry> drafts) {
        auth.lockUser(owner);
        List<Entry> saved=new ArrayList<>();
        for(Entry e:drafts) {
            validateEntry(owner,e,null);
            GeneratedKeyHolder key=new GeneratedKeyHolder();
            db.update(c->{
                PreparedStatement p=c.prepareStatement("INSERT INTO accounting_entries(user_id,entry_date,description,debit_account,credit_account,amount,adjustment) VALUES(?,?,?,?,?,?,?)",Statement.RETURN_GENERATED_KEYS);
                p.setLong(1,owner); p.setDate(2,java.sql.Date.valueOf(e.date())); p.setString(3,e.description().trim());
                p.setString(4,e.debitAccount()); p.setString(5,e.creditAccount()); p.setBigDecimal(6,e.amount()); p.setBoolean(7,e.adjustment()); return p;
            },key);
            saved.add(new Entry(e.date(),number(Objects.requireNonNull(key.getKey()).longValue(),e.adjustment()),e.description().trim(),e.debitAccount(),e.creditAccount(),e.amount()));
        }
        return saved;
    }
    @Transactional
    public Entry update(long owner,long id,Entry e) {
        auth.lockUser(owner);
        var rows=db.query("SELECT * FROM accounting_entries WHERE user_id=? AND id=?",(r,n)->entry(r),owner,id);
        if(rows.isEmpty()) throw ApiErrors.missing();
        Entry old=rows.getFirst(); validateEntry(owner,e,old);
        db.update("UPDATE accounting_entries SET entry_date=?,description=?,debit_account=?,credit_account=?,amount=? WHERE id=? AND user_id=?",
            java.sql.Date.valueOf(e.date()),e.description().trim(),e.debitAccount(),e.creditAccount(),e.amount(),id,owner);
        return new Entry(e.date(),old.entryNumber(),e.description().trim(),e.debitAccount(),e.creditAccount(),e.amount());
    }
    @Transactional
    public void deleteEntry(long owner,long id) {
        auth.lockUser(owner);
        if(db.update("DELETE FROM accounting_entries WHERE user_id=? AND id=?",owner,id)!=1) throw ApiErrors.missing();
    }
    @Transactional
    public Map<String,String> addAccount(long owner,Account a) {
        auth.lockUser(owner);
        db.update("INSERT INTO accounting_accounts(user_id,number,name,type,category,normal_balance) VALUES(?,?,?,?,?,?)",
            owner,a.number(),a.name().trim(),a.type(),a.category(),a.normalBalance());
        return accountMetadata(owner,a,"Account created.");
    }
    @Transactional
    public Map<String,String> updateAccount(long owner,String number,Account a) {
        auth.lockUser(owner);
        Account old=accounts(owner).stream().filter(x->x.number().equals(number)).findFirst().orElseThrow(ApiErrors::missing);
        if(!number.equals(a.number())) throw ApiErrors.bad("Account numbers cannot change.");
        Integer postings=db.queryForObject("SELECT COUNT(*) FROM accounting_entries WHERE user_id=? AND (debit_account=? OR credit_account=?)",Integer.class,owner,old.name(),old.name());
        if(postings!=null && postings>0 && (!old.name().equals(a.name().trim()) || !old.type().equals(a.type()) || !old.normalBalance().equals(a.normalBalance())))
            throw ApiErrors.bad("Accounts with postings retain their name, type and normal balance.");
        db.update("UPDATE accounting_accounts SET name=?,type=?,category=?,normal_balance=? WHERE user_id=? AND number=?",
            a.name().trim(),a.type(),a.category(),a.normalBalance(),owner,number);
        return accountMetadata(owner,a,"Account updated: "+a.name()+"; "+a.category()+"; "+(a.active()?"active":"inactive")+".");
    }
    private Map<String,String> accountMetadata(long owner,Account a,String event) {
        String key="accountHistory."+a.number();
        String line=LocalDateTime.now()+"|"+Base64.getEncoder().encodeToString(event.getBytes(StandardCharsets.UTF_8));
        String history=java.util.stream.Stream.concat(java.util.stream.Stream.of(line),settings(owner).getOrDefault(key,"").lines()).limit(50).collect(java.util.stream.Collectors.joining("\n"));
        Map<String,String> result=Map.of(key,history,"accountActive."+a.number(),Boolean.toString(a.active()));
        writeSettings(owner,result,true); return result;
    }
    @Transactional
    public void saveSettings(long owner,Map<String,String> changes) { auth.lockUser(owner); writeSettings(owner,changes,false); }
    private void writeSettings(long owner,Map<String,String> changes,boolean internal) {
        if(changes==null || changes.size()>100) throw ApiErrors.bad("Too many settings.");
        for(var e:changes.entrySet()) {
            if(e.getKey()==null || e.getKey().isBlank() || e.getKey().length()>64 || e.getValue()==null || e.getValue().getBytes(StandardCharsets.UTF_8).length>60000)
                throw ApiErrors.bad("A setting exceeds its size limit.");
            if(!internal && (e.getKey().startsWith("accountActive.") || e.getKey().startsWith("accountHistory.")))
                throw ApiErrors.bad("Change account status using the account editor.");
            db.update("INSERT INTO user_settings(user_id,setting_key,setting_value) VALUES(?,?,?) ON DUPLICATE KEY UPDATE setting_value=VALUES(setting_value)",owner,e.getKey(),e.getValue());
        }
    }
    @Transactional
    public void profile(long owner,Profile p) {
        auth.lockUser(owner);
        db.update("UPDATE users SET full_name=?,username=?,email=? WHERE id=?",p.fullName().trim(),p.username().trim(),p.email().trim(),owner);
        writeSettings(owner,p.preferences(),false);
    }
    @Transactional
    public String changePassword(long owner,PasswordChange p) {
        auth.checkPassword(owner,p.currentPassword());
        if(p.currentPassword().equals(p.newPassword())) throw ApiErrors.bad("Choose a different new password.");
        setPassword(owner,p.newPassword());
        return auth.issue(owner);
    }
    void setPassword(long owner,String password) {
        var h=AuthService.hashPassword(password);
        db.update("UPDATE users SET password_hash=?,password_salt=? WHERE id=?",h.hash(),h.salt(),owner);
        auth.revoke(owner); db.update("DELETE FROM api_password_resets WHERE user_id=?",owner);
    }
    @Transactional
    public void deleteUser(long owner,String password) {
        auth.checkPassword(owner,password);
        for(String table:List.of("api_sessions","api_password_resets","user_settings","accounting_entries","accounting_accounts"))
            db.update("DELETE FROM "+table+" WHERE user_id=?",owner);
        db.update("DELETE FROM users WHERE id=?",owner);
    }
}
