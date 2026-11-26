package com.balansync.api;

import java.io.*;
import java.util.List;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.context.annotation.*;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
class SecurityConfig {
    @Bean
    SecurityFilterChain security(HttpSecurity http,AuthService auth) throws Exception {
        return http.csrf(c->c.disable()).cors(c->c.disable())
            .sessionManagement(s->s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .requestCache(c->c.disable()).formLogin(c->c.disable()).httpBasic(c->c.disable()).logout(c->c.disable())
            .authorizeHttpRequests(a->a
                .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                .requestMatchers(HttpMethod.GET,"/health").permitAll()
                .requestMatchers(HttpMethod.POST,"/auth/login","/auth/register","/auth/reset/request","/auth/reset/verify","/auth/reset/finish").permitAll()
                .anyRequest().authenticated())
            .exceptionHandling(e->e.authenticationEntryPoint((req,res,ex)->json(res,401,"Please sign in to continue."))
                .accessDeniedHandler((req,res,ex)->json(res,403,"Access denied.")))
            .addFilterBefore(new ApiFilter(auth),UsernamePasswordAuthenticationFilter.class).build();
    }
    static void json(HttpServletResponse res,int code,String message) throws IOException {
        res.setStatus(code);res.setContentType("application/json");res.setHeader("Cache-Control","no-store");
        res.getWriter().write("{\"message\":\""+message+"\"}");
    }
    private static class ApiFilter extends OncePerRequestFilter {
        private final AuthService auth;
        ApiFilter(AuthService auth) { this.auth=auth; }
        @Override protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain) throws ServletException,IOException {
            res.setHeader("Cache-Control","no-store");
            byte[] body=req.getInputStream().readNBytes(1024*1024+1);
            if(body.length>1024*1024) { json(res,413,"Request is too large.");return; }
            String header=req.getHeader("Authorization");
            if(header!=null) {
                if(!header.startsWith("Bearer ")) { json(res,401,"Invalid session.");return; }
                try {
                    long owner=auth.authenticate(header.substring(7));
                    SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(owner,null,List.of()));
                } catch(ApiErrors.Failure e) { json(res,401,"Your session has expired. Please sign in again.");return; }
                catch(org.springframework.dao.DataAccessException e) { json(res,503,"The database is temporarily unavailable.");return; }
            }
            HttpServletRequestWrapper wrapped=new HttpServletRequestWrapper(req) {
                @Override public ServletInputStream getInputStream() {
                    ByteArrayInputStream input=new ByteArrayInputStream(body);
                    return new ServletInputStream() {
                        public int read() { return input.read(); }
                        public boolean isFinished() { return input.available()==0; }
                        public boolean isReady() { return true; }
                        public void setReadListener(ReadListener listener) { throw new UnsupportedOperationException(); }
                    };
                }
                @Override public BufferedReader getReader() { return new BufferedReader(new InputStreamReader(getInputStream(),java.nio.charset.StandardCharsets.UTF_8)); }
            };
            chain.doFilter(wrapped,res);
        }
    }
}
