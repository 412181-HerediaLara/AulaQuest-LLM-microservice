package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CheckpointRejectedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditProvenancePort;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

/** La carrera entre la prevalidación y credit_import_cohort (23514) se
 * clasifica contra lo que dejó el checkpoint ganador. */
class JdbcCreditProvenanceAdapterTest {
  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
  private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
  private final JdbcCreditProvenanceAdapter adapter = new JdbcCreditProvenanceAdapter(jdbc, manager);
  private final CreditProvenancePort.Checkpoint checkpoint = new CreditProvenancePort.Checkpoint(
      new CreditProvenancePort.Scope(UUID.randomUUID(), UUID.randomUUID()), "cut", "req", "00-11111111111111111111111111111111-1111111111111111-01");

  @BeforeEach
  void organizationIsProjected() {
    when(manager.getTransaction(any())).thenAnswer(call -> new SimpleTransactionStatus());
    when(jdbc.queryForObject(contains("course_organizations"), eq(Boolean.class), any(), any())).thenReturn(true);
  }

  @Test
  void aRaceWonByTheSameReferenceIsAReplay() {
    existingAfterTheRace(List.of(true));
    raceFails(new DataIntegrityViolationException("private", new SQLException("conflict", "23514")));
    assertThatCode(() -> adapter.checkpoint(checkpoint)).doesNotThrowAnyException();
  }

  @Test
  void aRaceWonByAnotherCheckpointIsANamedConflict() {
    existingAfterTheRace(List.of(false));
    raceFails(new DataIntegrityViolationException("private", new SQLException("conflict", "23514")));
    assertThatThrownBy(() -> adapter.checkpoint(checkpoint))
        .isInstanceOfSatisfying(CheckpointRejectedException.class, failure ->
            assertThat(failure.reason()).isEqualTo(CheckpointRejectedException.Reason.REFERENCE_CONFLICT));
  }

  @Test
  void anyOtherIntegrityFailureIsNeverHiddenAsAConflictOrAReplay() {
    // 23514 sin checkpoint ganador: otra invariante rota, sigue siendo 500.
    existingAfterTheRace(List.of());
    var broken = new DataIntegrityViolationException("private", new SQLException("other", "23514"));
    raceFails(broken);
    assertThatThrownBy(() -> adapter.checkpoint(checkpoint)).isSameAs(broken);
    // Una clave duplicada no se reclasifica: el advice la trata como carrera.
    var duplicate = new DuplicateKeyException("private", new SQLException("dup", "23505"));
    raceFails(duplicate);
    assertThatThrownBy(() -> adapter.checkpoint(checkpoint)).isSameAs(duplicate);
  }

  @SuppressWarnings("unchecked")
  private void existingAfterTheRace(List<Boolean> afterRace) {
    when(jdbc.query(contains("credit_economy_cohorts"), any(RowMapper.class), any()))
        .thenReturn(List.of(), afterRace);
  }

  private void raceFails(DataIntegrityViolationException failure) {
    when(jdbc.queryForObject(contains("credit_import_cohort"), eq(Object.class), any(), any(), any(), any(), any()))
        .thenThrow(failure);
  }
}
