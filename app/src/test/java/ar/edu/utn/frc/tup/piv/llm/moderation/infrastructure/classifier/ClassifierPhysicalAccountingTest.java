package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiModelPricePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.EconomicTelemetry;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayPhysicalAccounting;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayPhysicalScope;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PhysicalEvidence;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.TokenUsage;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpServerErrorException;

class ClassifierPhysicalAccountingTest {
  private final PhysicalAttemptPort physical = mock(PhysicalAttemptPort.class);
  private final AiModelPricePort prices = mock(AiModelPricePort.class);
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private final GatewayPhysicalAccounting observer = new GatewayPhysicalAccounting(physical, prices,
      new EconomicTelemetry(meters), true, ignored -> CourseAiMode.NO_AI);

  @BeforeEach
  void trace() {
    MDC.put(TraceContext.REQUEST_ID_MDC_KEY, "synthetic-request");
    MDC.put(TraceContext.TRACEPARENT_MDC_KEY, "synthetic-trace");
    when(physical.prepare(any())).thenReturn(true);
    when(prices.findSnapshot(any(), any(), any())).thenReturn(Optional.empty());
  }

  @AfterEach
  void clear() {
    MDC.clear();
    meters.close();
  }

  @ParameterizedTest
  @EnumSource(value = ModelFunction.class, names = {
      "SOCIAL_MODERATION", "SOCIAL_MODERATION_QUEUE", "SOCIAL_MODERATION_BATCH"})
  void realBoundaryHasOneCanonicalAttemptAndPreservesPartialUsage(ModelFunction function) {
    var attribution = new AiCallAttribution(AiCallDomain.PLATFORM, UUID.randomUUID(), null);
    GatewayPhysicalScope.operation(() -> observer.execute(function, attribution, Duration.ofSeconds(5), session -> {
      assertThat(ClassifierHttp.call("llama-guard", "actual-model", () -> "ok")).isEqualTo("ok");
      ClassifierHttp.usage(7, null);
      session.finish(PhysicalEvidence.Outcome.VALID);
      return null;
    }));
    var request = ArgumentCaptor.forClass(PhysicalAttemptPort.Request.class);
    verify(physical).prepare(request.capture());
    assertThat(request.getValue().operation().function()).isEqualTo(function);
    assertThat(request.getValue().attempt().target().credential()).isNull();
    assertThat(request.getValue().attempt().target().deploymentId()).isNull();
    assertThat(request.getValue().attempt().courseAiEnabled()).isFalse();
    var evidence = ArgumentCaptor.forClass(PhysicalEvidence.class);
    verify(physical, times(2)).record(any(), evidence.capture());
    assertThat(evidence.getValue().outcome()).isEqualTo(PhysicalEvidence.Outcome.VALID);
    assertThat(evidence.getValue().usage()).isEqualTo(new TokenUsage(7, null, TokenUsage.Quality.REPORTED));
  }

  @Test
  void legacyBoundaryDoesNotTouchDurablePorts() {
    assertThat(ClassifierHttp.call("omni-moderation", "model", () -> "legacy")).isEqualTo("legacy");
    ClassifierHttp.usage(null, null);
    assertThat(ClassifierHttp.parsed(() -> "parsed")).isEqualTo("parsed");
    verifyNoInteractions(physical, prices);
  }

  @Test
  void unknownUsageAndInvalidVerdictAreNotFabricatedAsZeroOrValid() {
    assertThatThrownBy(() -> GatewayPhysicalScope.operation(() -> observer.execute(ModelFunction.SOCIAL_MODERATION,
        AiCallAttribution.NONE, Duration.ofSeconds(5), session -> {
          ClassifierHttp.call("omni-moderation", "model", () -> "malformed");
          ClassifierHttp.usage(null, null);
          return ClassifierHttp.parsed(() -> { throw new IllegalStateException("invalid verdict"); });
        }))).isInstanceOf(IllegalStateException.class);
    var evidence = ArgumentCaptor.forClass(PhysicalEvidence.class);
    verify(physical, atLeastOnce()).record(any(), evidence.capture());
    assertThat(evidence.getAllValues()).anySatisfy(value -> {
      assertThat(value.outcome()).isEqualTo(PhysicalEvidence.Outcome.INVALID);
      assertThat(value.usage()).isEqualTo(TokenUsage.unknown());
    });
  }

  @Test
  void httpFailureKeepsOneAttemptAndOneMetricDespiteSubsequentFailureNotification() {
    assertThatThrownBy(() -> GatewayPhysicalScope.operation(() -> observer.execute(ModelFunction.SOCIAL_MODERATION_QUEUE,
        AiCallAttribution.NONE, Duration.ofSeconds(5), session -> ClassifierHttp.call("llama-guard", "model", () -> {
          throw new HttpServerErrorException(HttpStatus.SERVICE_UNAVAILABLE);
        })))).isInstanceOf(HttpServerErrorException.class);
    verify(physical).prepare(any());
    assertThat(meters.get("llm.gateway.economy.physical.observations").counter().count()).isEqualTo(1);
  }
}
