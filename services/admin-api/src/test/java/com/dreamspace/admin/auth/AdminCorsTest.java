package com.dreamspace.admin.auth;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class AdminCorsTest {
  @Test void productionAcceptsOnlyTheEffectiveOrigin() throws Exception {
    for (String profile : new String[]{"prod", "production"}) {
      var env = new MockEnvironment();
      env.setActiveProfiles(profile);
      var filter = new AdminAuthConfiguration().adminCorsFilter(env).getFilter();
      String site = "https://console.example.test:8443";
      for (String origin : new String[]{site, "https://console.example.test",
          "https://gallery.example.test:8443", "http://127.0.0.1:5174", "null"}) {
        var request = new MockHttpServletRequest("POST", "/api/admin/auth/login");
        request.setScheme("https");
        request.setServerName("console.example.test");
        request.setServerPort(8443);
        request.addHeader("Origin", origin);
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> response.setStatus(204));
        assertEquals(origin.equals(site) ? 204 : 403, response.getStatus(), origin);
        assertNull(response.getHeader("Access-Control-Allow-Origin"));
      }
    }
  }
}
