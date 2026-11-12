package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.CandidateEligibilityService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationServiceTestFactory;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class CodeAgentDeadlineTest {
  @Test
  void anExhaustedDeadlineNamesTheCodeAgentInTheErrorTheLogAndTheUsageRecord() {
    var ticker = new AtomicLong();
    var adapter = mock(ModelInvocationPort.class);
    var chains = mock(ModelCandidateChainPort.class);
    var eligibility = mock(CandidateEligibilityService.class);
    var usage = new GatewayUsageLog();
    var policy = GatewayPolicy.disabled();
    var executor = new GatewayExecutor(policy, new GatewayBudget(), usage,
        new ProviderBreakers(policy), new GatewayProperties.Tutor(), ticker::get);
    var candidate = new ModelCandidateChainPort.ModelCandidate(0,
        new ModelDeploymentSummary(UUID.randomUUID(), "fake", "model-a", "1", "ENABLED"), UUID.randomUUID());
    when(chains.loadRuntime(ModelFunction.CODE_AGENT)).thenAnswer(ignored -> {
      ticker.addAndGet(Duration.ofSeconds(2).toNanos());
      return new ModelCandidateChainPort.RuntimeChain(ModelFunction.CODE_AGENT, true, List.of(candidate));
    });
    when(eligibility.isEligible(candidate)).thenReturn(true);
    var service = ModelInvocationServiceTestFactory.create(mock(FunctionModelConfigRepository.class),
        mock(ModelDeploymentRepository.class), List.of(adapter), executor, chains, eligibility);
    var logger = (Logger) LoggerFactory.getLogger(ModelInvocationService.class);
    var appender = new ListAppender<ILoggingEvent>();
    appender.start();
    logger.addAppender(appender);
    try {
      assertThatThrownBy(() -> service.invoke(ModelFunction.CODE_AGENT, "system", "question", Duration.ofSeconds(1)))
          .isInstanceOf(ModelTimeoutException.class)
          .hasMessage("Se agotó el plazo de la operación CODE_AGENT");

      assertThat(appender.list).extracting(ILoggingEvent::getFormattedMessage)
          .anyMatch(message -> message.contains("function=CODE_AGENT"))
          .noneMatch(message -> message.contains("function=TUTOR"));
      assertThat(usage.recent(1).getFirst().function()).isEqualTo(ModelFunction.CODE_AGENT);
    } finally {
      logger.detachAppender(appender);
      appender.stop();
    }
    verify(adapter, never()).invoke(any(ResolvedModelInvocation.class));
  }
}
