package com.homestay.api;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.slf4j.LoggerFactory;
import java.io.IOException;
import java.util.UUID;
/** Correlation without logging contact data, cookies, signatures, bodies or query parameters. */
@Component
public final class RequestTraceFilter extends OncePerRequestFilter {
    @Override protected void doFilterInternal(@NonNull HttpServletRequest request,@NonNull HttpServletResponse response,@NonNull FilterChain chain)throws ServletException,IOException{
        String id=UUID.randomUUID().toString();response.setHeader("X-Request-ID",id);long start=System.nanoTime();
        try{chain.doFilter(request,response);}finally{String path=request.getServletPath();if(path.startsWith("/api/")&&!"/api/health".equals(path)&&(!request.getMethod().equals("GET")||response.getStatus()>=400)){
            String route=path.length()<=180&&path.matches("[A-Za-z0-9/_-]+")?path:"[invalid-route]";
            LoggerFactory.getLogger(RequestTraceFilter.class).info("request={} method={} route={} status={} durationMs={}",id,request.getMethod(),route,response.getStatus(),(System.nanoTime()-start)/1000000);
        }}
    }
}
