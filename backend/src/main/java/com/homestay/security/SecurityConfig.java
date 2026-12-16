package com.homestay.security;

import com.homestay.db.DBConnection;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.*;
import org.springframework.http.HttpMethod;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.*;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.*;
import org.springframework.security.web.authentication.session.*;
import org.springframework.security.web.context.*;
import org.springframework.security.web.header.HeaderWriterFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.security.web.csrf.*;
import org.springframework.web.cors.*;
import org.springframework.web.filter.OncePerRequestFilter;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.sql.*;
import java.util.*;

@Configuration
@DependsOn("databaseSettings")
// NOTE BACKEND: Cấu hình đăng nhập bằng cookie, CSRF, CORS và phân quyền admin/customer trước khi yêu cầu đi vào controller.
public class SecurityConfig {
    // NOTE BACKEND: Đăng ký bộ băm mật khẩu chung thành bean để các thành phần Spring dùng cùng thuật toán.
    @Bean PasswordEncoder passwordEncoder() { return PasswordHashing.encoder(); }
    // NOTE BACKEND: Lưu ngữ cảnh người dùng đã xác thực vào HTTP session phía server.
    @Bean SecurityContextRepository contextRepository() { return new HttpSessionSecurityContextRepository(); }
    // NOTE BACKEND: Gắn mã CSRF với session; các yêu cầu ghi phải gửi lại mã hợp lệ.
    @Bean HttpSessionCsrfTokenRepository csrfRepository() { return new HttpSessionCsrfTokenRepository(); }
    // NOTE BACKEND: Đổi session ID và làm mới CSRF khi xác thực thành công để phiên trước đăng nhập không được giữ nguyên.
    @Bean SessionAuthenticationStrategy sessionStrategy(HttpSessionCsrfTokenRepository csrf) {
        return new CompositeSessionAuthenticationStrategy(List.of(new ChangeSessionIdAuthenticationStrategy(),new CsrfAuthenticationStrategy(csrf)));
    }
    // NOTE BACKEND: Ghép nguồn tài khoản UserAccounts với PasswordEncoder để Spring kiểm tra tên đăng nhập và mật khẩu.
    @Bean AuthenticationManager authenticationManager(UserAccounts accounts,PasswordEncoder encoder) {
        DaoAuthenticationProvider provider=new DaoAuthenticationProvider(accounts);
        provider.setPasswordEncoder(encoder);
        return new ProviderManager(provider);
    }
    // NOTE BACKEND: Kiểm tra hash; prod chỉ cho ngoại lệ demo khi bật rõ cấu hình, đúng tên, vai trò và mật khẩu demo đã cấu hình.
    public ApplicationRunner checkAccountMigration() {return checkAccountMigration(new org.springframework.core.env.StandardEnvironment());}
    @Bean("checkAccountMigration")
    ApplicationRunner accountMigrationRunner(org.springframework.core.env.Environment environment) {
        return checkAccountMigration(environment);
    }
    // NOTE BACKEND: Kiểm tra hash; prod chỉ cho ngoại lệ demo khi bật rõ cấu hình, đúng tên, vai trò và mật khẩu demo đã cấu hình.
    public ApplicationRunner checkAccountMigration(org.springframework.core.env.Environment environment) {
        return _ -> {
            var policy = AccountStartupPolicy.from(environment);
            try(Connection conn=DBConnection.getConnection();PreparedStatement stmt=conn.prepareStatement(
                    "SELECT username,role,password,password_scheme FROM Users");ResultSet rs=stmt.executeQuery()) {
                while(rs.next()) {
                    policy.validate(rs.getString("username"),rs.getString("role"),
                            rs.getString("password"),rs.getString("password_scheme"));
                }
            }
        };
    }
    // NOTE BACKEND: Chỉ chấp nhận danh sách origin cụ thể khi dùng cookie xuyên origin; không cho ký tự đại diện *.
    @Bean CorsConfigurationSource corsConfiguration(@Value("${auth.allowed-origins:}") String origins) {
        CorsConfiguration config=new CorsConfiguration();
        List<String> allowed=Arrays.stream(origins.split(",")).map(origin -> origin.trim()).filter(s -> !s.isEmpty()).toList();
        if (allowed.stream().anyMatch(s -> s.contains("*"))) throw new IllegalArgumentException("AUTH_ALLOWED_ORIGINS must contain explicit origins");
        config.setAllowedOrigins(allowed); config.setAllowCredentials(true);
        config.setAllowedMethods(List.of("GET","POST","PUT","DELETE","OPTIONS"));
        config.setAllowedHeaders(List.of("Idempotency-Key","Content-Type","X-CSRF-TOKEN")); config.setMaxAge(600L);
        UrlBasedCorsConfigurationSource source=new UrlBasedCorsConfigurationSource();source.registerCorsConfiguration("/**",config);return source;
    }
    private static boolean pageNavigation(HttpServletRequest request) {
        return ("GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod()))
                && request.getServletPath().startsWith("/pages/");
    }

    private static void loginRedirect(HttpServletRequest request,HttpServletResponse response) throws IOException {
        String path=request.getServletPath();
        String login=request.getContextPath()+"/pages/login.html";
        if(path.matches("/pages/[a-zA-Z0-9_-]+[.]html") && !path.equals("/pages/login.html")) {
            String target=path+(request.getQueryString()==null?"":"?"+request.getQueryString());
            login+="?next="+java.net.URLEncoder.encode(target,java.nio.charset.StandardCharsets.UTF_8);
        }
        response.sendRedirect(login);
    }

    private static void sessionUnavailable(HttpServletResponse response) throws IOException {
        response.setStatus(503);
        response.setContentType("text/html;charset=UTF-8");
        response.setHeader("Cache-Control","no-store");
        response.setHeader("Retry-After","10");
        response.getWriter().write("""
            <!doctype html><html lang="vi"><meta charset="utf-8">
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <link rel="icon" href="../css/images/homestay-logo.svg">
            <title>Tạm thời gián đoạn — Homestay</title>
            <main style="max-width:32rem;margin:12vh auto;padding:1.5rem;font:1rem/1.6 system-ui;color:#293e32">
            <h1>Chưa thể kiểm tra phiên đăng nhập</h1>
            <p>Homestay đang gặp sự cố kết nối. Bạn có thể tải lại trang sau ít giây.</p>
            <a href="" style="display:inline-block;padding:.7rem 1.25rem;background:#293e32;color:white;border-radius:.6rem">Tải lại trang</a>
            </main></html>
            """);
    }

    // NOTE BACKEND: Lắp chuỗi bộ lọc và quy tắc đường dẫn: trang công khai, API đăng nhập, API chung và thao tác chỉ dành cho admin.
    @Bean SecurityFilterChain security(HttpSecurity http,SecurityContextRepository repository,
            HttpSessionCsrfTokenRepository csrf,UserAccounts accounts,
            @org.springframework.beans.factory.annotation.Qualifier("corsConfiguration") CorsConfigurationSource cors) throws Exception {
        http.formLogin(config -> config.disable()).httpBasic(config -> config.disable()).logout(config -> config.disable())
            .headers(h -> h
                .referrerPolicy(r -> r.policy(ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN))
                .contentSecurityPolicy(c -> c.policyDirectives(
                    "default-src 'self'; base-uri 'self'; object-src 'none'; frame-ancestors 'none'; "
                    + "script-src 'self'; script-src-attr 'unsafe-inline'; style-src 'self' 'unsafe-inline'; "
                    + "img-src 'self' data: blob:; font-src 'self' data:; form-action 'self' https://sandbox.vnpayment.vn")))
            .cors(c -> c.configurationSource(cors))
            .csrf(c -> c.csrfTokenRepository(csrf).ignoringRequestMatchers("/api/simulator/callback"))
            .securityContext(c -> c.securityContextRepository(repository).requireExplicitSave(true))
            .requestCache(c -> c.disable())
            .exceptionHandling(c -> c.authenticationEntryPoint((request, response, _) -> {
                if (request.getServletPath().startsWith("/api/")) SecurityJson.error(response,401,"UNAUTHENTICATED","Vui lòng đăng nhập lại!");
                else loginRedirect(request,response);
            }).accessDeniedHandler((request,response,error) -> {
                boolean authenticated=SecurityContextHolder.getContext().getAuthentication()!=null
                        && !(SecurityContextHolder.getContext().getAuthentication() instanceof AnonymousAuthenticationToken);
                boolean csrfError=error instanceof CsrfException;
                boolean publicLogin=java.util.Set.of("/api/auth/login","/api/auth/register","/api/auth/forgot-password","/api/auth/reset-password","/api/assistant/public-chat").contains(request.getServletPath());
                if (!authenticated && !publicLogin) SecurityJson.error(response,401,"UNAUTHENTICATED","Vui lòng đăng nhập lại!");
                else if (!csrfError && request.getServletPath().startsWith("/pages/")) {
                    response.setStatus(403);
                    response.setContentType("text/html;charset=UTF-8");
                    response.setHeader("Cache-Control","no-store");
                    response.getWriter().write("""
                        <!doctype html><html lang="vi"><meta charset="utf-8">
                        <meta name="viewport" content="width=device-width,initial-scale=1">
                        <link rel="icon" href="../css/images/homestay-logo.svg">
                        <title>Khu vực vận hành — Homestay</title><main>
                        <h1>Bạn không có quyền truy cập trang này</h1>
                        <p>Bạn có thể tìm và đặt phòng trực tuyến hoặc liên hệ cơ sở để được hỗ trợ.</p>
                        <a href="explore.html">Khám phá phòng</a> ·
                        <a href="account.html">Tài khoản của tôi</a> ·
                        <a href="support.html#contact-request">Liên hệ hỗ trợ</a></main></html>
                        """);
                }
                else SecurityJson.error(response,403,csrfError?"CSRF_INVALID":"FORBIDDEN",
                        csrfError?"Phiên xác nhận không hợp lệ. Vui lòng tải lại trang!":"Bạn không có quyền thực hiện thao tác này!");
            }))
            // NOTE BACKEND: Quy tắc được xét theo thứ tự từ trên xuống; đường dẫn cụ thể đặt trước mẫu rộng /pages/**.
            // API khách chỉ đọc dữ liệu đã gắn người đặt; nghiệp vụ tiếp tục kiểm tra sở hữu.
            // Ngoại lệ đọc khả dụng và danh mục dịch vụ phải đứng trước /api/bookings/**, /api/services/**.
            .authorizeHttpRequests(c -> c
                .requestMatchers("/api/me/**","/pages/member-bookings.html").denyAll()
                .requestMatchers(HttpMethod.GET,"/api/health","/api/health/readiness").permitAll()
                .requestMatchers(HttpMethod.POST,"/api/simulator/callback").permitAll()
                .requestMatchers(HttpMethod.GET,"/api/vnpay/ipn","/api/vnpay/return").permitAll()
                .requestMatchers(HttpMethod.POST,"/api/simulator/bookings/*/intents/*").hasAnyRole("ADMIN","CUSTOMER")
                .requestMatchers("/","/pages/landing.html","/pages/explore.html","/pages/reserve.html","/pages/login.html","/pages/policies.html","/pages/support.html","/pages/assistant.html","/css/**","/js/**","/ai/**","/favicon.ico","/error").permitAll()
                .requestMatchers(HttpMethod.POST,"/api/assistant/public-chat").permitAll()
                .requestMatchers("/api/assistant/documents","/api/assistant/support/reply").hasRole("ADMIN")
                .requestMatchers("/api/assistant/**").hasAnyRole("ADMIN","CUSTOMER")
                .requestMatchers(HttpMethod.GET,"/api/public/room-photos/*","/api/public/rooms","/api/public/rooms/*","/api/public/rooms/*/availability","/api/public/rooms/*/reviews","/api/public/properties","/api/public/services").permitAll()
                .requestMatchers(HttpMethod.HEAD,"/api/public/room-photos/*","/api/public/rooms","/api/public/rooms/*","/api/public/rooms/*/availability","/api/public/rooms/*/reviews","/api/public/properties","/api/public/services").permitAll()
                .requestMatchers(HttpMethod.GET,"/api/auth/csrf","/api/auth/session","/api/auth/capabilities").permitAll()
                .requestMatchers(HttpMethod.POST,"/api/auth/login","/api/auth/register","/api/auth/forgot-password","/api/auth/reset-password").permitAll()
                .requestMatchers("/api/auth/profile","/api/auth/me","/api/auth/logout","/api/auth/change-password","/api/auth/email-verification/**","/pages/account.html").hasAnyRole("ADMIN","CUSTOMER","RECEPTIONIST")
                .requestMatchers("/pages/guest-services.html","/pages/guest-bookings.html","/pages/documents.html").hasAnyRole("ADMIN","CUSTOMER")
                .requestMatchers(HttpMethod.GET,"/api/services/*/guest-policy").hasRole("ADMIN")
                .requestMatchers(HttpMethod.GET,"/api/services","/api/services/*").hasAnyRole("ADMIN","CUSTOMER")
                .requestMatchers(HttpMethod.GET,"/api/bookings/available-rooms").hasAnyRole("ADMIN","CUSTOMER")
                .requestMatchers(HttpMethod.GET,"/api/guest/bookings","/api/guest/bookings/*",
                    "/api/guest/bookings/*/services","/api/guest/bookings/*/payments","/api/guest/payments/*").hasAnyRole("ADMIN","CUSTOMER")
                .requestMatchers(HttpMethod.HEAD,"/api/guest/bookings","/api/guest/bookings/*",
                    "/api/guest/bookings/*/services","/api/guest/bookings/*/payments","/api/guest/payments/*").hasAnyRole("ADMIN","CUSTOMER")
                .requestMatchers(HttpMethod.POST,"/api/guest/quotes","/api/guest/quotes/*/review").hasAnyRole("ADMIN","CUSTOMER")
                .requestMatchers(HttpMethod.GET,"/api/guest/quotes/*").hasAnyRole("ADMIN","CUSTOMER")
                .requestMatchers(HttpMethod.HEAD,"/api/guest/quotes/*").hasAnyRole("ADMIN","CUSTOMER")
                .requestMatchers(HttpMethod.POST,"/api/guest/bookings","/api/guest/bookings/*/cancel-hold").hasAnyRole("ADMIN","CUSTOMER")
                .requestMatchers(HttpMethod.GET,"/api/guest/bookings/*/service-requests").hasAnyRole("ADMIN","CUSTOMER")
                .requestMatchers(HttpMethod.POST,"/api/guest/bookings/*/service-requests","/api/guest/bookings/*/service-requests/*/cancel").hasAnyRole("ADMIN","CUSTOMER")
                .requestMatchers(HttpMethod.GET,"/api/guest/bookings/*/ledger").hasAnyRole("ADMIN","CUSTOMER")
                .requestMatchers(HttpMethod.POST,"/api/guest/bookings/*/payment-intents","/api/guest/bookings/*/payment-intents/*/cancel").hasAnyRole("ADMIN","CUSTOMER")
                .requestMatchers(HttpMethod.GET,"/api/guest/bookings/*/change-requests","/api/guest/notices").hasAnyRole("ADMIN","CUSTOMER")
                .requestMatchers(HttpMethod.POST,"/api/guest/bookings/*/change-requests","/api/guest/bookings/*/change-requests/*/accept","/api/guest/bookings/*/change-requests/*/withdraw","/api/guest/bookings/*/refunds","/api/guest/notices/*/read").hasAnyRole("ADMIN","CUSTOMER")
                .requestMatchers(HttpMethod.GET,"/api/guest/bookings/*/room-options","/api/guest/bookings/*/extension-preview","/api/documents/entries/*","/api/documents/statements/*").hasAnyRole("ADMIN","CUSTOMER")
                .requestMatchers(HttpMethod.POST,"/api/guest/bookings/*/extend").hasAnyRole("ADMIN","CUSTOMER")
                .requestMatchers(HttpMethod.POST,"/api/guest/bookings/*/vnpay").hasRole("CUSTOMER")
                .requestMatchers(HttpMethod.GET,"/api/guest/room-watches").hasAnyRole("ADMIN","CUSTOMER")
                .requestMatchers(HttpMethod.POST,"/api/guest/room-watches","/api/guest/room-watches/*/cancel","/api/guest/room-watches/*/read").hasAnyRole("ADMIN","CUSTOMER")
                .requestMatchers("/api/guest/bookings/*/review").hasRole("CUSTOMER")
                .requestMatchers(HttpMethod.POST,"/api/guest/bookings/*/arrival-code").hasAnyRole("CUSTOMER","ADMIN")
                .requestMatchers(HttpMethod.POST,"/api/desk/arrival-lookup").hasAnyRole("ADMIN","RECEPTIONIST")
                .requestMatchers("/api/guest/favorites","/api/guest/favorites/*").hasAnyRole("CUSTOMER","ADMIN")
                .requestMatchers("/api/admin/reviews","/api/admin/reviews/*/reply","/api/admin/reviews/*/visibility","/pages/reviews.html").hasRole("ADMIN")
                .requestMatchers("/api/admin/vouchers","/api/admin/vouchers/*","/pages/vouchers.html").hasRole("ADMIN")
                .requestMatchers("/api/admin/expenses","/api/admin/expenses/**").hasRole("ADMIN")
                .requestMatchers("/api/guest/plus/**").hasRole("CUSTOMER")
                .requestMatchers("/api/desk/plus/**").hasAnyRole("ADMIN","RECEPTIONIST")
                .requestMatchers("/api/admin/plus/**").hasRole("ADMIN")
                .requestMatchers(HttpMethod.GET,"/api/public/review-images/*","/api/public/rooms/*/insights").permitAll()
                .requestMatchers("/api/guest/**").denyAll()
                .requestMatchers("/api/desk/assignments").hasRole("ADMIN")
                .requestMatchers(HttpMethod.GET,"/api/operations","/api/bookings/*/arrival","/api/checkout/preview/*","/api/desk/property","/api/desk/handover").hasAnyRole("ADMIN","RECEPTIONIST")
                .requestMatchers(HttpMethod.POST,"/api/desk/bookings","/api/desk/handover","/api/desk/handover/*/acknowledge","/api/rooms/*/housekeeping","/api/bookings/*/arrival","/api/checkout/*").hasAnyRole("ADMIN","RECEPTIONIST")
                .requestMatchers(HttpMethod.PUT,"/api/checkin/*").hasAnyRole("ADMIN","RECEPTIONIST")
                .requestMatchers("/pages/operations.html").hasAnyRole("ADMIN","RECEPTIONIST")
                .requestMatchers("/api/admin/properties","/api/admin/properties/*","/api/admin/rooms/*/photos","/api/admin/rooms/*/photos/*","/api/rooms","/api/rooms/**","/api/customers","/api/customers/**",
                    "/api/bookings","/api/bookings/**","/api/checkin/**","/api/checkout/**",
                    "/api/operations","/api/payments","/api/payments/**","/api/statistics/**","/api/services","/api/services/**").hasRole("ADMIN")
                .requestMatchers("/pages/bookings.html","/pages/customers.html","/pages/services.html",
                    "/pages/checkin.html","/pages/checkout.html","/pages/rooms.html","/pages/properties.html",
                    "/pages/statistics.html","/pages/rag-documents.html","/pages/payments.html").hasRole("ADMIN")
                .anyRequest().denyAll());
        // NOTE BACKEND: Mỗi yêu cầu đã đăng nhập được kiểm tra lại phiên bản/quyền trong database.
        // Nếu đã đổi quyền hoặc mật khẩu thì hủy session; lỗi truy cập database trả 503 thay vì cho qua.
        http.addFilterAfter(new OncePerRequestFilter() {
            @Override protected void doFilterInternal(@NonNull HttpServletRequest request,@NonNull HttpServletResponse response,@NonNull FilterChain chain)
                    throws ServletException,IOException {
                var auth=SecurityContextHolder.getContext().getAuthentication();
                if (auth!=null && auth.getPrincipal() instanceof AppUser user) {
                    try {
                        if (!accounts.sessionCurrent(user)) {
                            if (request.getSession(false)!=null) request.getSession(false).invalidate();
                            SecurityContextHolder.clearContext();
                            if(pageNavigation(request)) loginRedirect(request,response);
                            else SecurityJson.error(response,401,"UNAUTHENTICATED","Thông tin đăng nhập đã thay đổi. Vui lòng đăng nhập lại!");
                            return;
                        }
                    } catch(SQLException e) {
                        if(pageNavigation(request)) sessionUnavailable(response);
                        else SecurityJson.error(response,503,"AUTH_UNAVAILABLE","Không thể kiểm tra phiên đăng nhập. Vui lòng thử lại!");
                        return;
                    }
                }
                chain.doFilter(request,response);
            }
        },HeaderWriterFilter.class);
        return http.build();
    }
}
