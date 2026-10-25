package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ModerationDecisionCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ProviderVerdict;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RemoderationWorkItem;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RoundRobinModerationRouter;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationDecisionRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationEventPublisherPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationRemoderationQueuePort;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

/** MOD-H08: la clasificación corre atribuida a moderación, al curso y al emisor, en el hilo que llama al gateway. */
class ModerationAttributionScopeTest {

  private static final UUID COURSE = UUID.fromString("c0a80101-0000-4000-8000-000000000001");
  private static final UUID USER = UUID.fromString("7b1d6c1e-4d7a-4f4e-9a55-0c2f1d3b8a10");
  private static final ProviderVerdict VERDICT =
      new SeverityClassifier(Map.of()).assess(ClassificationResult.allow("llama-guard"));

  private final ModerationDecisionRepositoryPort repository = mock(ModerationDecisionRepositoryPort.class);
  private final ModerationRemoderationQueuePort queue = mock(ModerationRemoderationQueuePort.class);
  private final RoundRobinModerationRouter router = mock(RoundRobinModerationRouter.class);
  private final AtomicReference<AiCallAttribution> seen = new AtomicReference<>();

  private void routerRecordsTheScope() {
    when(router.classify(any(ClassificationRequest.class))).thenAnswer(call -> {
      seen.set(AiCallScope.current());
      return Optional.of(VERDICT);
    });
    when(router.route(any(ClassificationRequest.class))).thenAnswer(call -> {
      seen.set(AiCallScope.current());
      return new RoundRobinModerationRouter.Routing(VERDICT, false);
    });
  }

  @Test
  void theLiveDecisionClassifiesInsideAModerationScopeOfTheCourseAndSender() {
    routerRecordsTheScope();
    when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
    when(repository.insertCandidate(any(), any(), any())).thenAnswer(call -> call.getArgument(0));
    var service = new ModerationCandidateDecisionService(repository, queue, router, 2000);

    service.decideCandidate(new ModerationDecisionCommand(
        "msg-1", COURSE.toString(), new ModerationDecisionCommand.Sender("student", USER.toString()),
        "hola profe", Map.of(), List.of()));

    assertThat(seen.get().domain()).isEqualTo(AiCallDomain.MODERATION);
    assertThat(seen.get().courseCohortId()).isEqualTo(COURSE);
    assertThat(seen.get().userId()).isEqualTo(USER);
    assertThat(AiCallScope.current()).isEqualTo(AiCallAttribution.NONE);
  }

  @Test
  void aCourseThatIsNotAUuidLeavesTheAttributionEmptyInsteadOfFailingTheDecision() {
    routerRecordsTheScope();
    when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
    when(repository.insertCandidate(any(), any(), any())).thenAnswer(call -> call.getArgument(0));
    var service = new ModerationCandidateDecisionService(repository, queue, router, 2000);

    var decision = service.decideCandidate(new ModerationDecisionCommand(
        "msg-1", "curso-42", new ModerationDecisionCommand.Sender("student", null),
        "hola profe", Map.of(), List.of()));

    assertThat(decision).isNotNull();
    assertThat(seen.get().domain()).isEqualTo(AiCallDomain.MODERATION);
    assertThat(seen.get().courseCohortId()).isNull();
    assertThat(seen.get().userId()).isNull();
  }

  @Test
  void theRemoderationWorkerClassifiesInsideAModerationScopeOfTheItemsCourseAndSender() {
    routerRecordsTheScope();
    var decisions = mock(ModerationDecisionRepositoryPort.class);
    var events = mock(ModerationEventPublisherPort.class);
    when(router.candidateCount()).thenReturn(1);
    when(decisions.findLatestByKey("msg-9")).thenReturn(Optional.empty());
    when(decisions.insertSuperseding(any(), any(), any(), any(), any())).thenAnswer(call -> call.getArgument(1));
    var item = new RemoderationWorkItem(
        9, "msg-9", new RemoderationWorkItem.Origin(COURSE.toString(), USER.toString()),
        "hola profe", List.of(), 0);
    when(queue.claimNext(1)).thenReturn(List.of(item)).thenReturn(List.of());
    var worker = new ModerationRemoderationWorker(
        new ModerationRemoderationWorker.Storage(queue, decisions, TransactionOperations.withoutTransaction()),
        events,
        new ModerationRemoderationWorker.Classifiers(router),
        new ModerationRemoderationWorker.QueueSettings(10, 5, 5000, 60000),
        new SimpleMeterRegistry());

    worker.processQueue();

    assertThat(seen.get().domain()).isEqualTo(AiCallDomain.MODERATION);
    assertThat(seen.get().courseCohortId()).isEqualTo(COURSE);
    assertThat(seen.get().userId()).isEqualTo(USER);
    assertThat(AiCallScope.current()).isEqualTo(AiCallAttribution.NONE);
  }
}
