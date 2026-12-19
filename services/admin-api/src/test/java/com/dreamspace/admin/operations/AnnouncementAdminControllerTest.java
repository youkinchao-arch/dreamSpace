package com.dreamspace.admin.operations;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;

class AnnouncementAdminControllerTest {
  JdbcTemplate jdbc; AnnouncementAdminController controller;
  @BeforeEach void setUp() { jdbc = mock(JdbcTemplate.class); controller = new AnnouncementAdminController(jdbc); }
  @Test void invalidAnnouncementIsRejectedBeforeWrite() {
    var ex = assertThrows(ResponseStatusException.class, () -> controller.create(new AnnouncementAdminController.AnnouncementRequest("", "正文", "info", "", ""), new MockHttpServletRequest()));
    assertEquals(400, ex.getStatusCode().value()); verifyNoInteractions(jdbc);
  }
  @Test void publishOnlyUpdatesExistingNonArchivedAnnouncement() {
    UUID id = UUID.randomUUID();
    when(jdbc.queryForObject(contains("select count(*) from announcements"), eq(Integer.class), eq(id))).thenReturn(1);
    when(jdbc.update(contains("status='published'"), eq(id))).thenReturn(1);
    when(jdbc.queryForMap(contains("from announcements where id=?"), eq(id))).thenReturn(Map.of("id", id, "status", "published"));
    assertEquals("published", controller.publish(id).get("status"));
    verify(jdbc).update(contains("status='published'"), eq(id));
  }
  @Test void archivedAnnouncementCannotBePublished() {
    UUID id = UUID.randomUUID();
    when(jdbc.queryForObject(contains("select count(*) from announcements"), eq(Integer.class), eq(id))).thenReturn(1);
    when(jdbc.update(contains("status='published'"), eq(id))).thenReturn(0);
    var ex = assertThrows(ResponseStatusException.class, () -> controller.publish(id));
    assertEquals(400, ex.getStatusCode().value());
  }
  @Test void listUsesNewestFirstQuery() {
    var rows = List.<Map<String,Object>>of(Map.of("title", "维护通知"));
    when(jdbc.queryForList(contains("order by created_at desc"))).thenReturn(rows);
    assertSame(rows, controller.list());
  }
}
