package com.homestay.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;

/** Transport only. All AI, retrieval and support logic lives in ai-rag/. */
// NOTE API: Cầu nối HTTP từ /api/assistant sang dịch vụ Python chạy tại cổng 8091; không xử lý mô hình AI tại Java.
// @...Mapping xác định phương thức HTTP và đường dẫn; @RequestBody đọc JSON,
// @PathVariable đọc ID trong URL, @RequestParam đọc tham số sau dấu ?. Quyền truy cập nằm trong SecurityConfig.
@RestController
@RequestMapping("/api/assistant")
public class AssistantBridgeController {
    private final HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final Map<String,ArrayDeque<Long>> chatSessions = new HashMap<>();
    private final ArrayDeque<Long> publicCalls = new ArrayDeque<>();

    @PostMapping(value="/public-chat", consumes="application/json")
    public ResponseEntity<?> publicChat(HttpServletRequest request, @RequestBody String body) {
        if (body.length() > 5000) return ResponseEntity.badRequest().body(Map.of("success",false,"message","Yêu cầu quá lớn."));
        var session = request.getSession(false);
        if (session == null) {
            return ResponseEntity.status(401).body(Map.of("success",false,"message","Phiên đã hết hạn. Hãy tải lại trang rồi gửi lại câu hỏi."));
        }
        if (!allowPublicChat(session.getId())) {
            return ResponseEntity.status(429).header("Retry-After", "60")
                    .body(Map.of("success",false,"message","Bạn đã gửi nhiều câu hỏi. Hãy thử lại sau một phút."));
        }
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:8091/public-chat"))
                .timeout(Duration.ofSeconds(19)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        return send(builder);
    }

    private synchronized boolean allowPublicChat(String session) {
        long now = System.nanoTime(), cutoff = now - Duration.ofMinutes(1).toNanos();
        publicCalls.removeIf(stamp -> stamp <= cutoff);
        if (publicCalls.size() >= 180) return false;
        chatSessions.values().removeIf(calls -> {
            calls.removeIf(stamp -> stamp <= cutoff);
            return calls.isEmpty();
        });
        var calls = chatSessions.computeIfAbsent(session, _ -> new ArrayDeque<>());
        if (calls.size() >= 8) return false;
        calls.addLast(now);
        publicCalls.addLast(now);
        return true;
    }
    @PostMapping({"/chat","/support/reply"})
    public ResponseEntity<?> submit(HttpServletRequest request,@RequestBody(required=false) String body) {
        return forward(request,body);
    }

    // NOTE API: Chuyển tiếp GET/POST cho /support và /documents.
    // Giữ phương thức, nội dung JSON, cookie và mã CSRF; trả mã HTTP/nội dung từ dịch vụ Python.
    // Giới hạn nội dung và thời gian chờ; trả 503 nếu dịch vụ chưa sẵn sàng. Quyền được chặn tại SecurityConfig.
    @RequestMapping(value={"/support","/documents"},method={RequestMethod.GET,RequestMethod.POST})
    public ResponseEntity<?> forward(HttpServletRequest request,@RequestBody(required=false) String body) {
        if(body!=null && body.length()>40000) return ResponseEntity.badRequest().body(Map.of("success",false,"message","Yêu cầu quá lớn."));
        String route=request.getServletPath().substring("/api/assistant".length());
        var builder=HttpRequest.newBuilder(URI.create("http://127.0.0.1:8091"+route)).timeout(Duration.ofSeconds(55))
            .header("Content-Type","application/json");
        for(String header:new String[]{"Cookie","X-CSRF-TOKEN","Idempotency-Key"}) {
            String value=request.getHeader(header);if(value!=null)builder.header(header,value);
        }
        builder.method(request.getMethod(),body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(body));
        return send(builder);
    }

    private ResponseEntity<?> send(HttpRequest.Builder builder) {
        try {
            var response=client.send(builder.build(),HttpResponse.BodyHandlers.ofString());
            return ResponseEntity.status(response.statusCode()).header("Content-Type","application/json; charset=utf-8")
                .header("Cache-Control","no-store").body(response.body());
        } catch(Exception error) {
            if(error instanceof InterruptedException)Thread.currentThread().interrupt();
            return ResponseEntity.status(503).body(Map.of("success",false,"message","Dịch vụ AI/Support chưa sẵn sàng. Vui lòng thử lại sau."));
        }
    }
}
