package com.dreamspace.user.generation;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class GenerationTagServiceTest {
  @Test void normalizesTagsInStableOrderAndRejectsDuplicatesAndExcess() {
    UUID high = UUID.fromString("ffffffff-ffff-ffff-ffff-ffffffffffff");
    UUID low = UUID.fromString("00000000-0000-0000-0000-000000000001");
    assertEquals(List.of(low, high), GenerationTagService.normalize(List.of(high, low)));
    assertThrows(GenerationTagService.InvalidTagSelectionException.class,
        () -> GenerationTagService.normalize(List.of(low, low)));
    assertThrows(GenerationTagService.InvalidTagSelectionException.class,
        () -> GenerationTagService.normalize(List.of(low, high, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID())));
    assertEquals(List.of(), GenerationTagService.normalize(null));
  }

  @Test void suggestionsClampResultLimitAndEscapeLikeWildcards() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.query(anyString(), any(RowMapper.class), any(), any(), any(), anyInt())).thenReturn(List.of());
    assertTrue(new GenerationTagService(jdbc).suggest("%_", 100).isEmpty());
    verify(jdbc).query(contains("limit ?"), any(RowMapper.class), eq("%_"), eq("%\\%\\_%"), eq("%\\%\\_%"), eq(20));
  }

  @Test void disabledOrUnknownIdsAreRejectedBeforeAssociationWrites() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    UUID id = UUID.randomUUID();
    when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(List.of());
    assertThrows(GenerationTagService.InvalidTagSelectionException.class,
        () -> new GenerationTagService(jdbc).requireEnabled(List.of(id)));
    verify(jdbc, never()).update(anyString(), any(Object[].class));
  }
}
