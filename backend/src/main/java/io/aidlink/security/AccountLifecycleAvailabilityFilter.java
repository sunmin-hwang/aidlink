package io.aidlink.security;

import io.aidlink.user.application.AccountLifecycleService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.*;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;

final class AccountLifecycleAvailabilityFilter extends OncePerRequestFilter {
    private final AccountLifecycleService lifecycle;
    AccountLifecycleAvailabilityFilter(AccountLifecycleService lifecycle) {this.lifecycle=lifecycle;}
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)
            throws IOException,ServletException {
        if(request.getRequestURI().startsWith("/api/")&&!lifecycle.available()) {
            response.setStatus(503);response.setHeader("Cache-Control","no-store");
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write("{\"message\":\"계정 데이터 확인 중입니다. 잠시 후 다시 시도해 주세요.\"}");return;
        }
        chain.doFilter(request,response);
    }
}
