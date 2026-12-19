package com.dreamspace.shared.credits;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class GenerationReviewPolicyTest {
  @Test
  void databaseFailureReadingPolicyIsNotSwallowed() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    GenerationSettlementService settlement = mock(GenerationSettlementService.class);
    when(jdbc.queryForObject(anyString(), eq(Boolean.class)))
        .thenThrow(new DataAccessResourceFailureException("database unavailable"));

    assertThrows(DataAccessResourceFailureException.class,
        () -> new GenerationReviewPolicy(jdbc, settlement).apply(UUID.randomUUID()));
    verifyNoMoreInteractions(settlement);
    verify(jdbc, never()).update(anyString(), any(Object[].class));
  }

  @Test
  void requiredReviewLeavesAssetsPending() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    GenerationSettlementService settlement = mock(GenerationSettlementService.class);
    when(jdbc.queryForObject(anyString(), eq(Boolean.class))).thenReturn(true);

    new GenerationReviewPolicy(jdbc, settlement).apply(UUID.randomUUID());

    verify(jdbc, never()).update(anyString(), any(Object[].class));
    verifyNoInteractions(settlement);
  }
}
