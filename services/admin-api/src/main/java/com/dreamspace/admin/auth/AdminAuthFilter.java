package com.dreamspace.admin.auth;

import com.dreamspace.shared.api.ErrorCode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.filter.OncePerRequestFilter;

/** Authenticates admin API requests and returns stable, non-HTML error bodies. */
public class AdminAuthFilter extends OncePerRequestFilter {
  private final AdminAuthService auth;
  private final JdbcTemplate jdbc;

  public AdminAuthFilter(AdminAuthService auth) { this(auth, null); }
  public AdminAuthFilter(AdminAuthService auth, JdbcTemplate jdbc) {
    this.auth = auth;
    this.jdbc = jdbc;
  }

  @Override
  protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
      throws ServletException, IOException {
    String path = req.getRequestURI();
    if (path.equals("/api/admin/auth/login") || path.startsWith("/actuator/")) {
      chain.doFilter(req, res);
      return;
    }

    String header = req.getHeader("Authorization");
    AdminAuthService.Session session = null;
    boolean authorized = false;
    try {
      if (header == null || !header.startsWith("Bearer ")) {
        throw new AdminAuthService.UnauthorizedException();
      }
      session = auth.require(header.substring(7));
      // The concrete service either returns a session or throws. Keep a null
      // result harmless for lightweight servlet tests and alternate adapters.
      if (session != null) {
        req.setAttribute("dreamspace.admin.employeeNo", session.employeeNo());
        req.setAttribute("dreamspace.admin.permissions", Set.of(session.permissions()));
        req.setAttribute("dreamspace.admin.generationRead", Set.of(session.permissions()).contains("generation.read"));
        req.setAttribute("dreamspace.admin.canReleaseGeneration",
            Set.of(session.permissions()).containsAll(Set.of("generation.write", "entitlements.write")));
        String required = requiredPermission(req);
        if (required != null && !Set.of(session.permissions()).contains(required)) {
          writeError(req, res, 403, ErrorCode.FORBIDDEN, "Insufficient permission");
          return;
        }
      }
      authorized = true;
      chain.doFilter(req, res);
    } catch (AdminAuthService.UnauthorizedException e) {
      writeError(req, res, 401, ErrorCode.UNAUTHORIZED, "Authentication required");
    } finally {
      // Keep an audit trail when an authenticated write reaches the controller
      // but the controller returns a business error. This is deliberately after
      // the chain so the recorded status is the actual HTTP response.
      if (authorized && session != null && jdbc != null && Set.of("POST", "PUT", "PATCH", "DELETE").contains(req.getMethod())) {
        jdbc.update("insert into admin_operation_audits(employee_no,http_method,path,status,request_id) values(?,?,?,?,?)",
            session.employeeNo(), req.getMethod(), req.getRequestURI(), res.getStatus(), requestId(req));
      }
    }
  }

  private static String requiredPermission(HttpServletRequest req) {
    String path = req.getRequestURI();
    String method = req.getMethod();
    // Authentication above is still mandatory for both personal session operations.
    if ((path.equals("/api/admin/auth/me") && method.equals("GET"))
        || (path.equals("/api/admin/auth/logout") && method.equals("POST"))) return null;
    if (path.startsWith("/api/admin/auth/") || path.startsWith("/api/admin/access/audits")) return "admin.auth";
    if (path.matches("/api/admin/access/roles/[^/]+/permissions")) return method.equals("GET") ? "access.read" : "access.roles.write";
    if (path.startsWith("/api/admin/access")) return method.equals("GET") ? "access.read" : "access.write";
    if (path.startsWith("/api/admin/users")) return method.equals("GET") ? "users.read" : "users.write";
    if (path.startsWith("/api/admin/models/transfer/")) return "models.transfer";
    if (path.equals("/api/admin/models/credentials/reencrypt")) return "models.credentials.rotate";
    if (path.equals("/api/admin/models/drafts/preview") && method.equals("POST")) return "models.read";
    if (path.matches("/api/admin/models/drafts/[^/]+/pricing") && method.equals("PUT")) return "system_settings.write";
    if (path.startsWith("/api/admin/models")) return method.equals("GET") ? "models.read" : "models.write";
    if (path.startsWith("/api/admin/entitlements") || path.startsWith("/api/admin/refunds"))
      return method.equals("GET") ? "entitlements.read" : "entitlements.write";
    if (path.startsWith("/api/admin/payments")) return method.equals("GET") ? "entitlements.read" : "entitlements.write";
    if (path.matches("/api/admin/generation/inspirations/[^/]+") && method.equals("DELETE")) return null;
    if (path.startsWith("/api/admin/generation")) return method.equals("GET") ? "generation.read" : "generation.write";
    if (path.startsWith("/api/admin/dashboard")) return "dashboard.read";
    if (path.equals("/api/admin/operations/pricing")) return method.equals("GET") ? "system_settings.read" : "system_settings.write";
    if (path.startsWith("/api/admin/operations")) return method.equals("GET") ? "operations.read" : "operations.write";
    if (path.startsWith("/api/admin/system-settings")) return method.equals("GET") ? "system_settings.read" : "system_settings.write";
    if (path.startsWith("/api/admin/announcements")) return method.equals("GET") ? "announcements.read" : "announcements.write";
    return null;
  }

  private static void writeError(HttpServletRequest req, HttpServletResponse res, int status,
      ErrorCode code, String message) throws IOException {
    if (res.isCommitted()) return;
    String requestId = requestId(req);
    res.setStatus(status);
    res.setCharacterEncoding(StandardCharsets.UTF_8.name());
    res.setContentType("application/json");
    res.setHeader("X-Request-Id", requestId);
    res.getWriter().write("{\"code\":\"" + json(code.name()) + "\",\"message\":\"" + json(message)
        + "\",\"requestId\":\"" + json(requestId) + "\"}");
  }

  private static String requestId(HttpServletRequest req) {
    Object attribute = req.getAttribute("requestId");
    if (attribute != null && !attribute.toString().isBlank()) return attribute.toString();
    String header = req.getHeader("X-Request-Id");
    return header == null || header.isBlank() || header.length() > 128 ? UUID.randomUUID().toString() : header;
  }

  private static String json(String value) {
    return value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\r", "\\r").replace("\n", "\\n");
  }
}
