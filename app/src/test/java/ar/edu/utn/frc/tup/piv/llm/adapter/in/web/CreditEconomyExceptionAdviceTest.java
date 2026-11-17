package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits.EconomicContractUpgradeRequired;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.CannotCreateTransactionException;

class CreditEconomyExceptionAdviceTest {
  private final CreditEconomyAdvice advice = new CreditEconomyAdvice();

  @Test
  void conflictPreservesCorrelationWithoutExposingSources() {
    var request = correlated();
    var problem = new ApiExceptionHandler().economicContractUpgrade(new EconomicContractUpgradeRequired(), request);
    assertThat(problem.getStatus()).isEqualTo(409);
    assertThat(problem.getProperties()).containsEntry("code", "economic_contract_upgrade_required")
        .containsEntry("request_id", "request-123")
        .containsEntry("traceparent", "00-11111111111111111111111111111111-1111111111111111-01");
    assertThat(problem.getDetail()).doesNotContain("credential", "fingerprint", "secret");
  }

  @Test
  void invalidDataInPersistenceIsAnInternalErrorNotARetryableOutage() {
    var problem = advice.internal(new DataIntegrityViolationException("private constraint detail"), correlated());
    assertThat(problem.getStatus()).isEqualTo(500);
    assertThat(problem.getProperties()).containsEntry("code", "credit_internal_error")
        .containsEntry("request_id", "request-123");
    assertThat(problem.getDetail()).doesNotContain("private", "constraint");
  }

  @Test
  void aCheckViolationIsNeverPresentedAsAClientConflict() {
    // Una invariante rota (held/reserved, límites, checkpoint inmutable) sigue
    // alertando como 500; la carrera del checkpoint se clasifica en su adapter.
    for (var other : new DataIntegrityViolationException[] {
        new DataIntegrityViolationException("private", new java.sql.SQLException("held exceeds reserved", "23514")),
        new DataIntegrityViolationException("private", new java.sql.SQLException("fk", "23503"))}) {
      var problem = advice.internal(other, correlated());
      assertThat(problem.getStatus()).isEqualTo(500);
      assertThat(problem.getProperties()).containsEntry("code", "credit_internal_error");
      assertThat(problem.getDetail()).doesNotContain("private", "held");
    }
  }

  @Test
  void checkpointPreconditionsHaveTheirOwnPublicCodes() {
    var conflict = advice.checkpointRejected(new ar.edu.utn.frc.tup.piv.llm.application.port.out.CheckpointRejectedException(
        ar.edu.utn.frc.tup.piv.llm.application.port.out.CheckpointRejectedException.Reason.REFERENCE_CONFLICT), correlated());
    var unverified = advice.checkpointRejected(new ar.edu.utn.frc.tup.piv.llm.application.port.out.CheckpointRejectedException(
        ar.edu.utn.frc.tup.piv.llm.application.port.out.CheckpointRejectedException.Reason.ORGANIZATION_UNVERIFIED),
        correlated());
    assertThat(conflict.getStatus()).isEqualTo(409);
    assertThat(unverified.getStatus()).isEqualTo(409);
    assertThat(conflict.getProperties()).containsEntry("code", "credit_checkpoint_conflict")
        .containsEntry("request_id", "request-123");
    assertThat(unverified.getProperties()).containsEntry("code", "credit_checkpoint_organization_unverified");
    // Cubre otra referencia u otra organización: el texto no elige una.
    assertThat(conflict.getDetail()).isEqualTo("La cohorte ya tiene un checkpoint distinto");
  }

  @Test
  void onlyTransientFailuresAreUnavailable() {
    for (Exception failure : new Exception[] {new QueryTimeoutException("private"),
        new DataAccessResourceFailureException("private"), new CannotCreateTransactionException("private")}) {
      var problem = advice.unavailable(failure, correlated());
      assertThat(problem.getStatus()).isEqualTo(503);
      assertThat(problem.getProperties()).containsEntry("code", "credit_store_unavailable");
      assertThat(problem.getDetail()).doesNotContain("private");
    }
  }

  @Test
  void concurrentDuplicateAndStateConflictsAreConflictsWithoutTheirMessages() {
    var duplicate = advice.duplicate(new DuplicateKeyException("private key"), correlated());
    var state = advice.conflict(new IllegalStateException("private state"), correlated());
    var invalid = advice.invalid(new IllegalArgumentException("private value"), correlated());
    assertThat(duplicate.getStatus()).isEqualTo(409);
    assertThat(state.getStatus()).isEqualTo(409);
    assertThat(invalid.getStatus()).isEqualTo(400);
    assertThat(duplicate.getProperties()).containsEntry("code", "credit_state_conflict");
    assertThat(invalid.getProperties()).containsEntry("code", "credit_request_invalid");
    assertThat(duplicate.getDetail() + state.getDetail() + invalid.getDetail()).doesNotContain("private");
  }

  private static MockHttpServletRequest correlated() {
    var request = new MockHttpServletRequest();
    request.addHeader("X-Request-Id", "request-123");
    request.addHeader("traceparent", "00-11111111111111111111111111111111-1111111111111111-01");
    return request;
  }
}
