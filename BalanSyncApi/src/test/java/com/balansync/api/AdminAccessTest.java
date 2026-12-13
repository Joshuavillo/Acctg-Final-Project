package com.balansync.api;

import com.fasterxml.jackson.databind.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:admin;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa","spring.datasource.password=","spring.datasource.driver-class-name=org.h2.Driver",
    "spring.sql.init.mode=always","logging.level.org.springframework=WARN"})
@AutoConfigureMockMvc
class AdminAccessTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    private static final String PASSWORD="AdminTest123!";
    record User(long id,String name,String token) { }
    private User user(boolean admin) throws Exception {
        String name="adm_"+UUID.randomUUID().toString().replace("-","");
        request(post("/auth/register"),null,Map.of("fullName","Admin test","username",name,"email",name+"@example.invalid","phone","","password",PASSWORD),201);
        JsonNode login=login(name,200); long id=login.path("session").path("userId").asLong();
        assertFalse(login.path("admin").asBoolean());
        if(admin) db.update("INSERT INTO api_user_access(user_id,role,suspended) VALUES(?,'ADMIN',FALSE)",id);
        return new User(id,name,login.path("token").asText());
    }
    private JsonNode login(String name,int code) throws Exception { return request(post("/auth/login"),null,Map.of("identifier",name,"password",PASSWORD),code); }
    private JsonNode request(MockHttpServletRequestBuilder request,String token,Object body,int code) throws Exception {
        if(token!=null) request.header("Authorization","Bearer "+token);
        if(body!=null) request.contentType("application/json").content(json.writeValueAsBytes(body));
        byte[] response=mvc.perform(request).andExpect(status().is(code)).andReturn().getResponse().getContentAsByteArray();
        return response.length==0?json.nullNode():json.readTree(response);
    }
    @Test void anonymousAndOrdinaryUsersCannotReadOrMutateAdministration() throws Exception {
        User ordinary=user(false), target=user(false);
        for(String path:List.of("/admin/overview","/admin/users","/admin/logs")) {
            request(get(path),null,null,401); request(get(path),ordinary.token(),null,403);
        }
        assertFalse(request(get("/admin/access"),ordinary.token(),null,200).path("admin").asBoolean());
        request(put("/admin/users/"+target.id()+"/access"),ordinary.token(),Map.of("suspended",true,"reason","Unauthorized attempt"),403);
        request(post("/admin/users/"+target.id()+"/revoke-sessions"),ordinary.token(),Map.of("reason","Unauthorized attempt"),403);
        request(put("/settings"),ordinary.token(),Map.of("role","ADMIN","admin","true"),200);
        assertFalse(login(ordinary.name(),200).path("admin").asBoolean(),"Preferences cannot grant privileges");
        request(get("/me"),target.token(),null,200);
    }
    @Test void suspensionRevokesSessionsBlocksOnlineLoginAndCanBeReversed() throws Exception {
        User admin=user(true), target=user(false);
        assertTrue(login(admin.name(),200).path("admin").asBoolean());
        request(put("/admin/users/"+target.id()+"/access"),admin.token(),Map.of("suspended",true,"reason","Access review"),200);
        request(get("/me"),target.token(),null,401); login(target.name(),403);
        request(put("/admin/users/"+target.id()+"/access"),admin.token(),Map.of("suspended",false,"reason","Review completed"),200);
        login(target.name(),200);
        var events=request(get("/admin/logs").param("search",target.name()),admin.token(),null,200).path("items");
        assertTrue(events.toString().contains("USER_SUSPENDED")); assertTrue(events.toString().contains("USER_ACTIVATED"));
        assertTrue(events.toString().contains(admin.name())); assertFalse(events.toString().contains(PASSWORD)); assertFalse(events.toString().contains(target.token()));
    }
    @Test void adminAccountsAndOwnSessionsAreProtected() throws Exception {
        User admin=user(true), other=user(true);
        for(User target:List.of(admin,other)) {
            request(put("/admin/users/"+target.id()+"/access"),admin.token(),Map.of("suspended",true,"reason","Not permitted"),400);
            request(post("/admin/users/"+target.id()+"/revoke-sessions"),admin.token(),Map.of("reason","Not permitted"),400);
        }
        request(delete("/me"),admin.token(),Map.of("password",PASSWORD),400);
        request(get("/admin/overview"),admin.token(),null,200);
    }
    @Test void revocationAndRoleChangesTakeEffectForAlreadyIssuedTokens() throws Exception {
        User admin=user(true), target=user(false);
        request(post("/admin/users/"+target.id()+"/revoke-sessions"),admin.token(),Map.of("reason","Lost device"),200);
        request(get("/me"),target.token(),null,401); login(target.name(),200);
        db.update("UPDATE api_user_access SET role='USER' WHERE user_id=?",admin.id());
        request(get("/admin/users"),admin.token(),null,403);
    }
    @Test void overviewSearchPaginationAndValidationUseRealStoredData() throws Exception {
        User admin=user(true), target=user(false);
        var overview=request(get("/admin/overview"),admin.token(),null,200);
        assertTrue(overview.path("users").asLong()>=2); assertEquals("Connected",overview.path("database").asText());
        var page=request(get("/admin/users").param("search",target.name()),admin.token(),null,200);
        assertEquals(1,page.path("total").asInt()); assertEquals(target.id(),page.path("items").get(0).path("id").asLong());
        assertFalse(page.toString().contains("password")); assertFalse(page.toString().contains("token"));
        assertEquals(0,request(get("/admin/users").param("page","100"),admin.token(),null,200).path("items").size());
        request(get("/admin/users").param("page","-1"),admin.token(),null,400);
        request(get("/admin/logs").param("outcome","invalid'"),admin.token(),null,400);
        request(put("/admin/users/"+target.id()+"/access"),admin.token(),Map.of("suspended",true,"reason"," "),400);
        request(put("/admin/users/9223372036854775807/access"),admin.token(),Map.of("suspended",true,"reason","Missing user"),404);
    }
    @Test void failedLoginsAndCloudWritesAreLoggedWithoutSensitivePayloads() throws Exception {
        User admin=user(true), target=user(false);
        request(post("/auth/login"),null,Map.of("identifier",target.name(),"password","DoNotLogThisSecret123!"),401);
        request(put("/settings"),target.token(),Map.of("companyName","PrivateCompanyName"),200);
        var events=request(get("/admin/logs"),admin.token(),null,200).path("items").toString();
        assertTrue(events.contains("SETTINGS_WRITE")); assertTrue(events.contains("LOGIN")); assertTrue(events.contains("FAILED"));
        assertFalse(events.contains("DoNotLogThisSecret")); assertFalse(events.contains("PrivateCompanyName"));
        assertFalse(events.contains(target.token()));
    }

    @Test void failedAuditInsertRollsBackSuspensionAndSessionRevocation() throws Exception {
        User admin=user(true), target=user(false);
        db.execute("ALTER TABLE api_audit_events ADD CONSTRAINT test_reject_suspension CHECK (action <> 'USER_SUSPENDED' OR target_id <> "+target.id()+")");
        try {
            request(put("/admin/users/"+target.id()+"/access"),admin.token(),Map.of("suspended",true,"reason","Must roll back"),503);
            assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM api_user_access WHERE user_id=? AND suspended=TRUE",Integer.class,target.id()));
            request(get("/me"),target.token(),null,200);
        } finally { db.execute("ALTER TABLE api_audit_events DROP CONSTRAINT test_reject_suspension"); }
    }
}
