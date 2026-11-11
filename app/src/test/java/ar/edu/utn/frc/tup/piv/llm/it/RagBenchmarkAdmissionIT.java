package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagBenchmarkAdmission;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagBenchmarkRun;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagModality;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class RagBenchmarkAdmissionIT extends AbstractIntegrationIT {
  @Autowired private RagBenchmarkAdmission admission;

  @Test
  void replayDoesNotComputeAndDifferentParametersCannotReuseTheKey() {
    var request = request();
    var actor = actor();
    String key = UUID.randomUUID().toString();
    var first = admission.run(request, actor, key, () -> {
      assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
      return result(request);
    });
    assertThat(admission.run(request, actor, key, () -> { throw new AssertionError("duplicate embedding"); }))
        .isEqualTo(first);
    assertThatThrownBy(() -> admission.run(request(), actor, key,
        () -> { throw new AssertionError("changed cohort must not invoke"); })).isInstanceOf(CodedException.class);
  }

  @Test
  void anUncertainFailureKeepsTheClaimInsteadOfPayingAgain() {
    var request = request();
    var actor = actor();
    String key = UUID.randomUUID().toString();
    assertThatThrownBy(() -> admission.run(request, actor, key,
        () -> { throw new IllegalStateException("failure after dispatch"); })).isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> admission.run(request, actor, key,
        () -> { throw new AssertionError("uncertain inference repeated"); })).isInstanceOf(CodedException.class);
  }

  @Test
  void aRejectionBeforeEmbeddingReleasesTheKeyForTheNextRequest() {
    var request = request();
    var actor = actor();
    String key = UUID.randomUUID().toString();
    assertThatThrownBy(() -> admission.run(request, actor, key, () -> {
      throw new CourseAiDisabledException(request.courseCohortId(), AiCallDomain.RAG);
    })).isInstanceOf(CourseAiDisabledException.class);

    // Sin liberar, la clave respondería "en curso" para siempre.
    var retried = admission.run(request, actor, key, () -> result(request));
    assertThat(retried.courseCohortId()).isEqualTo(request.courseCohortId());
  }

  @Test
  void identicalKeysFromDifferentAdministratorsHaveIndependentRuns() {
    var request = request();
    String key = UUID.randomUUID().toString();
    var first = admission.run(request, actor(), key, () -> result(request));
    var second = admission.run(request, actor(), key, () -> result(request));

    assertThat(second.id()).isNotEqualTo(first.id());
    assertThat(second.courseCohortId()).isEqualTo(first.courseCohortId());
  }

  @Test
  void concurrentRequestIsRejectedBeforeComputingASecondTime() throws Exception {
    var request = request();
    var actor = actor();
    String key = UUID.randomUUID().toString();
    var entered = new CountDownLatch(1);
    var finish = new CountDownLatch(1);
    try (var executor = Executors.newSingleThreadExecutor()) {
      var first = executor.submit(ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext
          .propagateCurrent(() -> admission.run(request, actor, key, () -> {
        entered.countDown();
        try {
          assertThat(finish.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException failure) {
          Thread.currentThread().interrupt();
          throw new IllegalStateException(failure);
        }
        return result(request);
      }))::get);
      try {
        assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
        assertThatThrownBy(() -> admission.run(request, actor, key,
            () -> { throw new AssertionError("concurrent inference"); })).isInstanceOf(CodedException.class);
      } finally {
        finish.countDown();
      }
      assertThat(first.get(15, TimeUnit.SECONDS).courseCohortId()).isEqualTo(request.courseCohortId());
    }
  }

  private RagBenchmarkAdmission.Request request() {
    return new RagBenchmarkAdmission.Request(UUID.randomUUID(), null, RagModality.CON_IA);
  }

  private CallerIdentity actor() {
    return CallerIdentity.ofUser(UUID.randomUUID(), "benchmark-regression", null);
  }

  private RagBenchmarkRun result(RagBenchmarkAdmission.Request request) {
    return new RagBenchmarkRun(UUID.randomUUID(), request.courseCohortId(), OffsetDateTime.now(java.time.ZoneOffset.UTC),
        0, 0, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, true, List.of());
  }
}
