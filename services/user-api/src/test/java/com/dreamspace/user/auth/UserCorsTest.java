package com.dreamspace.user.auth;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class UserCorsTest {
  @Test void permitsBrowserRecyclePreflightAndActualDelete() throws Exception {
    var filter = new UserAuthConfiguration().userCorsFilter().getFilter();
    var preflight = new MockHttpServletRequest("OPTIONS", "/api/user/generation/tasks/test");
    preflight.addHeader("Origin", "http://127.0.0.1:5173");
    preflight.addHeader("Access-Control-Request-Method", "DELETE");
    preflight.addHeader("Access-Control-Request-Headers", "authorization");
    var response = new MockHttpServletResponse();
    filter.doFilter(preflight, response, (req, res) -> fail("Preflight must terminate at CORS"));
    assertEquals(200, response.getStatus());
    assertTrue(response.getHeader("Access-Control-Allow-Methods").contains("DELETE"));
    var delete = new MockHttpServletRequest("DELETE", "/api/user/generation/tasks/test");
    delete.addHeader("Origin", "http://127.0.0.1:5173");
    var actual = new MockHttpServletResponse();
    filter.doFilter(delete, actual, (req, res) -> ((jakarta.servlet.http.HttpServletResponse) res).setStatus(204));
    assertEquals(204, actual.getStatus());
  }

  @Test void rejectsUntrustedOrigin() throws Exception {
    var request = new MockHttpServletRequest("DELETE", "/api/user/generation/tasks/test");
    request.addHeader("Origin", "http://untrusted.example");
    var response = new MockHttpServletResponse();
    new UserAuthConfiguration().userCorsFilter().getFilter().doFilter(request, response,
        (req, res) -> fail("Untrusted origin must not reach controller"));
    assertEquals(403, response.getStatus());
  }
}
