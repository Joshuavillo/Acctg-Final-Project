package com.balansync.api;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Stores event metadata only, never request bodies, passwords or session tokens. */
@Service
public class AuditService {
    private final JdbcTemplate db;
    AuditService(JdbcTemplate db) { this.db=db; }
    void record(Long actor, Long target, String action, String outcome, String detail) {
        db.update("INSERT INTO api_audit_events(actor_id,target_id,action,outcome,detail) VALUES(?,?,?,?,?)",
                actor,target,action,outcome,detail);
    }
    void request(Long actor,String method,String path,int status) {
        String action;
        if(path.startsWith("/admin/")) {
            if(status<400) return;
            action=status==401 || status==403?"ADMIN_ACCESS_DENIED":"ADMIN_REQUEST_FAILED";
        } else if(path.equals("/auth/login")) action="LOGIN";
        else if(path.equals("/auth/logout")) action="LOGOUT";
        else if(path.equals("/auth/register")) action="REGISTER";
        else if(path.startsWith("/auth/reset/")) action="PASSWORD_RECOVERY";
        else if(method.equals("GET")) return;
        else if(path.equals("/sync")) action="SYNC";
        else if(path.equals("/me/password")) action="PASSWORD_CHANGE";
        else if(path.equals("/me")) action=method.equals("DELETE")?"ACCOUNT_DELETE":"PROFILE_WRITE";
        else if(path.equals("/settings")) action="SETTINGS_WRITE";
        else if(path.equals("/entries") || path.matches("/entries/[0-9]+")) action="ENTRY_WRITE";
        else if(path.equals("/accounts") || path.matches("/accounts/[A-Za-z0-9-]{1,30}")) action="ACCOUNT_WRITE";
        else return;
        try { record(actor,null,action,status<400?"SUCCESS":"FAILED",method+" request · HTTP "+status); }
        catch(org.springframework.dao.DataAccessException ex) {
            org.slf4j.LoggerFactory.getLogger(getClass()).error("Could not persist an activity event; inspect database availability.");
        }
    }
}
