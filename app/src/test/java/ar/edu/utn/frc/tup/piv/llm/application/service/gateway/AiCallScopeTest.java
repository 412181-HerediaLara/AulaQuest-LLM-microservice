package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

class AiCallScopeTest {

  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID USER = UUID.randomUUID();

  @Test
  void withoutAScopeTheCallIsUnattributed() {
    assertThat(AiCallScope.current()).isEqualTo(AiCallAttribution.NONE);
  }

  @Test
  void theBodySeesTheAttributionAndItsResultIsReturned() {
    var attribution = new AiCallAttribution(AiCallDomain.TUTOR, COURSE, USER);

    var seen = AiCallScope.with(attribution, AiCallScope::current);

    assertThat(seen).isEqualTo(attribution);
    assertThat(AiCallScope.current()).isEqualTo(AiCallAttribution.NONE);
  }

  @Test
  void aNestedScopeRestoresTheOuterOneWhenItEnds() {
    var outer = new AiCallAttribution(AiCallDomain.TUTOR, COURSE, USER);
    var inner = new AiCallAttribution(AiCallDomain.GENERATOR, COURSE, null);

    AiCallScope.with(
        outer,
        () -> {
          assertThat(AiCallScope.with(inner, AiCallScope::current)).isEqualTo(inner);
          assertThat(AiCallScope.current()).isEqualTo(outer);
          return null;
        });

    assertThat(AiCallScope.current()).isEqualTo(AiCallAttribution.NONE);
  }

  @Test
  void aFailingBodyStillClosesTheScope() {
    var attribution = new AiCallAttribution(AiCallDomain.AGENT, COURSE, USER);

    assertThatThrownBy(
            () ->
                AiCallScope.with(
                    attribution,
                    () -> {
                      throw new IllegalStateException("fallo");
                    }))
        .isInstanceOf(IllegalStateException.class);

    assertThat(AiCallScope.current()).isEqualTo(AiCallAttribution.NONE);
  }

  @Test
  void concurrentCoursesKeepTheirOwnAttributionAndReleaseReusedWorkers() throws Exception {
    var first = new AiCallAttribution(AiCallDomain.TUTOR, COURSE, USER);
    var second = new AiCallAttribution(AiCallDomain.RAG, UUID.randomUUID(), UUID.randomUUID());
    var barrier = new CyclicBarrier(2);
    try (var pool = Executors.newFixedThreadPool(2)) {
      var one = pool.submit(() -> checkConcurrentScope(first, barrier));
      var two = pool.submit(() -> checkConcurrentScope(second, barrier));
      assertThat(one.get(5, TimeUnit.SECONDS)).isEqualTo(AiCallAttribution.NONE);
      assertThat(two.get(5, TimeUnit.SECONDS)).isEqualTo(AiCallAttribution.NONE);
    }
  }

  private static AiCallAttribution checkConcurrentScope(
      AiCallAttribution attribution, CyclicBarrier barrier) {
    AiCallScope.with(attribution, () -> {
      try {
        barrier.await(5, TimeUnit.SECONDS);
      } catch (Exception failure) {
        throw new IllegalStateException(failure);
      }
      assertThat(AiCallScope.current()).isEqualTo(attribution);
      return null;
    });
    return AiCallScope.current();
  }


  @Test
  void workerPropagationRestoresAttributionTraceAndPhysicalCorrelationEvenOnFailure() throws Exception {
    var outer = new AiCallAttribution(AiCallDomain.TUTOR, COURSE, USER);
    var worker = new AiCallAttribution(AiCallDomain.PLATFORM, null, null);
    try (var pool = java.util.concurrent.Executors.newSingleThreadExecutor()) {
      org.slf4j.MDC.put("requestId", "caller");
      AiCallScope.with(outer, () ->
          ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayPhysicalScope.operation(() -> {
            var operation = ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayPhysicalScope.currentOperation();
            var propagated = AiCallScope.propagate(() -> {
              assertThat(AiCallScope.current()).isEqualTo(outer);
              assertThat(org.slf4j.MDC.get("requestId")).isEqualTo("caller");
              assertThat(ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayPhysicalScope.currentOperation())
                  .isSameAs(operation);
              throw new IllegalStateException("synthetic");
            });
            try {
              pool.submit(() -> AiCallScope.with(worker, () -> {
                org.slf4j.MDC.put("requestId", "worker");
                assertThatThrownBy(propagated::get).isInstanceOf(IllegalStateException.class);
                assertThat(AiCallScope.current()).isEqualTo(worker);
                assertThat(org.slf4j.MDC.get("requestId")).isEqualTo("worker");
                assertThat(ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayPhysicalScope.currentOperation())
                    .isNull();
                org.slf4j.MDC.clear();
                return null;
              })).get(5, java.util.concurrent.TimeUnit.SECONDS);
            } catch (Exception failure) {
              throw new IllegalStateException(failure);
            }
            return null;
          }));
      assertThat(AiCallScope.current()).isEqualTo(AiCallAttribution.NONE);
      assertThat(org.slf4j.MDC.get("requestId")).isEqualTo("caller");
    } finally {
      org.slf4j.MDC.clear();
    }
  }

  @Test
  void lenientAttributionKeepsValidIdsAndDropsTheRest() {
    var valid = AiCallAttribution.lenient(AiCallDomain.AGENT, COURSE.toString(), " " + USER + " ");
    var invalid = AiCallAttribution.lenient(AiCallDomain.AGENT, "no-es-uuid", "  ");
    var missing = AiCallAttribution.lenient(null, null, null);

    assertThat(valid.courseCohortId()).isEqualTo(COURSE);
    assertThat(valid.userId()).isEqualTo(USER);
    assertThat(invalid.courseCohortId()).isNull();
    assertThat(invalid.userId()).isNull();
    assertThat(missing).isEqualTo(AiCallAttribution.NONE);
  }

  @Test
  void calibrationAuthoringIsScopedAndRestoredEvenWhenNested() {
    assertThat(AiCallScope.isCalibrationAuthoring()).isFalse();

    AiCallScope.withCalibrationAuthoring(() -> {
      assertThat(AiCallScope.isCalibrationAuthoring()).isTrue();
      AiCallScope.withCalibrationAuthoring(AiCallScope::isCalibrationAuthoring);
      assertThat(AiCallScope.isCalibrationAuthoring()).isTrue();
      return null;
    });

    assertThat(AiCallScope.isCalibrationAuthoring()).isFalse();
  }

  @Test
  void calibrationAuthoringIsClearedWhenTheBodyThrows() {
    assertThatThrownBy(() -> AiCallScope.withCalibrationAuthoring(() -> {
      throw new IllegalStateException("boom");
    })).isInstanceOf(IllegalStateException.class);

    assertThat(AiCallScope.isCalibrationAuthoring()).isFalse();
  }

  @Test
  void propagateCarriesTheCalibrationMarkToAnotherThread() throws Exception {
    var seen = new AtomicBoolean();
    var plain = new AtomicBoolean(true);
    var executor = Executors.newSingleThreadExecutor();
    try {
      var marked = AiCallScope.withCalibrationAuthoring(
          () -> AiCallScope.propagate(() -> AiCallScope.isCalibrationAuthoring()));
      var unmarked = AiCallScope.propagate(() -> AiCallScope.isCalibrationAuthoring());
      seen.set(executor.submit(marked::get).get(5, TimeUnit.SECONDS));
      plain.set(executor.submit(unmarked::get).get(5, TimeUnit.SECONDS));
    } finally {
      executor.shutdownNow();
    }

    assertThat(seen).isTrue();
    assertThat(plain).isFalse();
  }
  @Test
  void propagateClearsAndRestoresAnExistingCalibrationMark() {
    var unmarked = AiCallScope.propagate(AiCallScope::isCalibrationAuthoring);
    AiCallScope.withCalibrationAuthoring(() -> {
      assertThat(unmarked.get()).isFalse();
      assertThat(AiCallScope.isCalibrationAuthoring()).isTrue();
      return null;
    });
  }

}
