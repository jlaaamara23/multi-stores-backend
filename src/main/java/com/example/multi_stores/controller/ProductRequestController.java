package com.example.multi_stores.controller;

import com.example.multi_stores.entity.ProductRequest;
import com.example.multi_stores.entity.User;
import com.example.multi_stores.entity.UserRole;
import com.example.multi_stores.repository.ProductRequestRepository;
import com.example.multi_stores.repository.UserRepository;
import com.example.multi_stores.service.EmailService;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * "We'll find it for you cheaper": a customer describes a product; it is saved and emailed to admins and staff.
 * Public (no login), so it is limited to a few requests per hour from one address.
 */
@RestController
@RequestMapping("/api/product-requests")
public class ProductRequestController {

    private static final Logger log = LoggerFactory.getLogger(ProductRequestController.class);
    private static final int MAX_PER_HOUR = 5;
    private static final ConcurrentHashMap<String, Deque<Long>> recentByIp = new ConcurrentHashMap<>();

    private final ProductRequestRepository requests;
    private final UserRepository users;
    private final EmailService emailService;

    public ProductRequestController(ProductRequestRepository requests, UserRepository users, EmailService emailService) {
        this.requests = requests;
        this.users = users;
        this.emailService = emailService;
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> create(@RequestBody Map<String, String> body, HttpServletRequest http) {
        String name = clean(body == null ? null : body.get("name"), 120);
        String phone = clean(body == null ? null : body.get("phone"), 20);
        String description = clean(body == null ? null : body.get("description"), 1000);
        String link = clean(body == null ? null : body.get("link"), 500);
        if (name == null || description == null || phone == null || !phone.replaceAll("[^0-9+]", "").matches("\\+?\\d{9,15}")) {
            return ResponseEntity.badRequest().body(Map.of("error", "Name, a valid phone and the product are required"));
        }
        if (link != null && !link.matches("(?i)https?://\\S+")) {
            link = null;
        }
        if (!allow(clientIp(http))) {
            return ResponseEntity.status(429).body(Map.of("error", "Too many requests. Please try again later."));
        }

        ProductRequest r = new ProductRequest();
        r.setName(name);
        r.setPhone(phone);
        r.setDescription(description);
        r.setLink(link);
        r.setCreatedAt(Instant.now());
        r = requests.save(r);

        try {
            String html = "<div dir=\"rtl\" style=\"font-family:Arial,sans-serif\">"
                    + "<h2>בקשה למוצר #" + r.getId() + "</h2>"
                    + "<p><b>שם:</b> " + esc(name) + "</p>"
                    + "<p><b>טלפון:</b> " + esc(phone) + "</p>"
                    + "<p><b>מה מחפשים:</b><br>" + esc(description).replace("\n", "<br>") + "</p>"
                    + (link != null ? "<p><b>קישור:</b> " + esc(link) + "</p>" : "")
                    + "<p>להחזיר ללקוח תשובה עם מחיר.</p></div>";
            List<String> to = users.findAll().stream()
                    .filter(u -> u.getRole() == UserRole.ADMIN || u.getRole() == UserRole.STAFF)
                    .map(User::getEmail).filter(e -> e != null && !e.isBlank()).distinct().toList();
            for (String email : to) {
                emailService.sendHtmlEmail(email, "בקשה למוצר #" + r.getId() + " - JIBI", html);
            }
        } catch (Exception e) {
            log.error("Failed to email product request {}: {}", r.getId(), e.getMessage());
        }
        return ResponseEntity.ok(Map.of("id", r.getId()));
    }

    private static boolean allow(String ip) {
        long now = System.currentTimeMillis();
        Deque<Long> times = recentByIp.computeIfAbsent(ip, k -> new ArrayDeque<>());
        synchronized (times) {
            while (!times.isEmpty() && now - times.peekFirst() > 3_600_000L) times.pollFirst();
            if (times.size() >= MAX_PER_HOUR) return false;
            times.addLast(now);
            return true;
        }
    }

    private static String clientIp(HttpServletRequest http) {
        String fwd = http.getHeader("X-Forwarded-For");
        return fwd != null && !fwd.isBlank() ? fwd.split(",")[0].trim() : http.getRemoteAddr();
    }

    private static String clean(String s, int max) {
        if (s == null || s.isBlank()) return null;
        s = s.trim();
        return s.length() > max ? s.substring(0, max) : s;
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
