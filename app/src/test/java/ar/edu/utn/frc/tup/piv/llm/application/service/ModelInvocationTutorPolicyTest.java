package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.IdempotencyRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayPolicy;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.ConversationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.MessageRepository;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

class ModelInvocationTutorPolicyTest {
  private static final String PRIVATE = "synthetic-body-prompt-key-private";
  private final UUID deploymentId = UUID.randomUUID();
  private final FunctionModelConfigRepository configs = mock(FunctionModelConfigRepository.class);
  private final ModelDeploymentRepository deployments = mock(ModelDeploymentRepository.class);
  private final ModelInvocationPort port = mock(ModelInvocationPort.class);

  @ParameterizedTest
  @EnumSource(ProviderFailureCategory.class)
  void aSingleCandidatePreservesUnavailableAndDoesNotDuplicateBusinessEffects(ProviderFailureCategory category) {
    var models = models(category);
    var idempotency = mock(IdempotencyRepository.class);
    when(idempotency.replay(anyString(), any(), any(), anyString())).thenReturn(Optional.empty());
    var audit = mock(AuditRepository.class);
    var conversations = mock(ConversationRepository.class);
    var messages = mock(MessageRepository.class);
    when(messages.findByConversationId(any())).thenReturn(List.of());
    when(conversations.save(any())).thenAnswer(call -> call.getArgument(0));
    var tutor = new TutorInteractionService(models,
        new TutorInteractionService.Bookkeeping(idempotency, audit, new ObjectMapper()),
        new TutorInteractionService.ConversationStore(conversations, messages),
        new TutorMetrics(), 2500);
    var actor = new CallerIdentity("practice-service", UUID.randomUUID(), "req-policy", "trace-policy");
    var request = new TutorInteractionService.Request(
        new TutorInteractionService.Request.Identity(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()),
        new TutorInteractionService.Request.Content("¿Cómo organizo los pasos?", null),
        new TutorInteractionService.Request.Safety("low", null));

    var response = tutor.respond(request, UUID.randomUUID(), actor);

    assertThat(response.state()).isEqualTo("unavailable");
    assertThat(response.message()).isIn(
        TutorUnavailability.studentMessage(TutorUnavailability.Cause.TIMEOUT, "es"),
        TutorUnavailability.studentMessage(TutorUnavailability.Cause.CAPACITY, "es"),
        TutorUnavailability.studentMessage(TutorUnavailability.Cause.PROVIDER, "es")).doesNotContain(PRIVATE);
    verify(port).invoke(any(ResolvedModelInvocation.class));
    verify(deployments).byId(deploymentId);
    verify(deployments, never()).listEnabledDeployments();
    verify(messages, times(2)).save(any());
    verify(audit).record(anyString(), anyString(), any(), any(), anyString());
    verify(idempotency).complete(anyString(), any(), any(), any(), any());
  }

  @Test
  void evaluatorKeepsLegacyRetriesEvenForNormalizedInvalidRequest() {
    var models = models(ProviderFailureCategory.INVALID_REQUEST);
    assertThatThrownBy(() -> models.invoke(ModelFunction.EVALUATOR, "s", "p", Duration.ofSeconds(1)))
        .isInstanceOf(ModelUnavailableException.class).hasMessage("Fallo al invocar el modelo de evaluator");
    verify(port, times(3)).invoke(any(ResolvedModelInvocation.class));
    verify(deployments).byId(deploymentId);
  }

  @Test
  void technicalObservationRetainsOriginalFactsAndCorrelationButNoPrivateData() {
    var models = models(ProviderFailureCategory.CAPACITY_LIMITED);
    var logger = (Logger) LoggerFactory.getLogger(ModelInvocationService.class);
    var appender = new ListAppender<ILoggingEvent>();
    appender.start();
    logger.addAppender(appender);
    MDC.put("requestId", "req-policy");
    MDC.put("traceparent", "00-0123456789abcdef0123456789abcdef-0123456789abcdef-01");
    try {
      assertThatThrownBy(() -> models.invoke(ModelFunction.TUTOR, PRIVATE, PRIVATE, Duration.ofSeconds(1)))
          .isInstanceOf(ModelUnavailableException.class).hasMessage("Fallo al invocar el modelo de tutor");
      assertThat(appender.list).hasSize(1);
      var event = appender.list.getFirst();
      assertThat(event.getFormattedMessage()).contains(deploymentId.toString(), "CAPACITY_LIMITED", "NEXT_CANDIDATE",
          "provider=fake", "model=model", "progress=NEXT_CANDIDATE", "terminal=NONE", "attempts=1")
          .doesNotContain(PRIVATE);
      assertThat(event.getThrowableProxy()).isNull();
      assertThat(event.getMDCPropertyMap()).containsEntry("requestId", "req-policy")
          .containsKey("traceparent");
    } finally {
      MDC.remove("requestId");
      MDC.remove("traceparent");
      logger.detachAppender(appender);
      appender.stop();
    }
  }

  @Test
  void unconfiguredAndDisabledTutorStopWithoutLookingUpProviders() {
    var models = ModelInvocationServiceTestFactory.create(configs, deployments, port);
    when(configs.findConfiguration(ModelFunction.TUTOR)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> models.invoke(ModelFunction.TUTOR, "s", "p", Duration.ofSeconds(1)))
        .isInstanceOf(ModelUnavailableException.class).hasMessage("La función tutor no tiene modelo asignado");
    when(configs.findConfiguration(ModelFunction.TUTOR))
        .thenReturn(Optional.of(new FunctionModelConfiguration(deploymentId, false)));
    assertThatThrownBy(() -> models.invoke(ModelFunction.TUTOR, "s", "p", Duration.ofSeconds(1)))
        .isInstanceOf(ModelUnavailableException.class).hasMessage("La función tutor está deshabilitada");
    verify(port, never()).invoke(any(ResolvedModelInvocation.class));
    verify(deployments, never()).byId(any());
  }

  private ModelInvocationService models(ProviderFailureCategory category) {
    var config = new FunctionModelConfiguration(deploymentId, true);
    when(configs.findConfiguration(ModelFunction.TUTOR)).thenReturn(Optional.of(config));
    when(configs.findConfiguration(ModelFunction.EVALUATOR)).thenReturn(Optional.of(config));
    when(deployments.byId(deploymentId)).thenReturn(Optional.of(
        new ModelDeploymentSummary(deploymentId, "fake", "model", "1", "ENABLED")));
    when(port.invoke(any(ResolvedModelInvocation.class))).thenThrow(new ProviderException("PROVIDER_INVOCATION_FAILED", "safe",
        new RuntimeException(PRIVATE), ProviderFailure.of(category)));
    var fast = new GatewayPolicy(3, Duration.ZERO, 2, 50f, Duration.ofMinutes(1));
    return ModelInvocationServiceTestFactory.create(configs, deployments, port,
        new GatewayExecutor(fast, new GatewayBudget(), new GatewayUsageLog()));
  }
}
