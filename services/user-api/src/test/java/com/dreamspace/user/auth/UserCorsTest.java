package com.dreamspace.user.auth;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class UserCorsTest {
  @Test void permitsBrowserRecyclePreflightAndActualDelete() throws Exception {
    var filter = new UserAuthConfiguration().userCorsFilter(new MockEnvironment()).getFilter();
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
    new UserAuthConfiguration().userCorsFilter(new MockEnvironment()).getFilter().doFilter(request, response,
        (req, res) -> fail("Untrusted origin must not reach controller"));
    assertEquals(403, response.getStatus());
  }

  @Test void productionRejectsOtherSitesAndLocalDevelopmentOrigins() throws Exception {
    for (String profile : new String[]{"prod", "production"}) {
      var env = new MockEnvironment();
      env.setActiveProfiles(profile);
      var filter = new UserAuthConfiguration().userCorsFilter(env).getFilter();
      String site = "https://gallery.example.test";
      for (String origin : new String[]{site, "https://gallery.example.test:8443",
          "https://console.example.test", "http://localhost:5173", "null"}) {
        var request = new MockHttpServletRequest("POST", "/api/user/auth/login");
        request.setScheme("https");
        request.setServerName("gallery.example.test");
        request.setServerPort(443);
        request.addHeader("Origin", origin);
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> response.setStatus(204));
        assertEquals(origin.equals(site) ? 204 : 403, response.getStatus(), origin);
        assertNull(response.getHeader("Access-Control-Allow-Origin"));
      }
    }
  }
}
