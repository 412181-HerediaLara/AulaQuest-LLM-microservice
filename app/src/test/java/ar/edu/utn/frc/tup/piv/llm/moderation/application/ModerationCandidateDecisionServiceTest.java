package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ModerationDecisionCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionEnum;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RoundRobinModerationRouter;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityThresholds;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationDecisionRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationRemoderationQueuePort;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * H03-01: el caso de uso central clasifica candidato + contexto, verifica idempotencia antes de
 * llamar al proveedor y produce decisión + severidad. H03-04: la decisión se persiste sin texto.
 * H06-03: ante caída persiste PENDING y encola en la misma transacción.
 */
class ModerationCandidateDecisionServiceTest {

    private final ModerationDecisionRepositoryPort repository = mock(ModerationDecisionRepositoryPort.class);
    private final ModerationRemoderationQueuePort queue = mock(ModerationRemoderationQueuePort.class);
    private final RoundRobinModerationRouter router = mock(RoundRobinModerationRouter.class);
    private final SeverityClassifier severity = new SeverityClassifier(Map.of(
            "default", new SeverityThresholds(0.5, 0.85),
            "fake", new SeverityThresholds(0.5, 0.85)));
    private final ModerationCandidateDecisionService service =
            new ModerationCandidateDecisionService(repository, queue, router, severity);

    @BeforeEach
    void setUp() {
        // La persistencia idempotente devuelve la decisión dada (H03-04).
        when(repository.insertIfAbsent(any(), any(), any(), any()))
                .thenAnswer(inv -> inv.getArgument(0));
    }

    private ModerationDecisionCommand command(String candidate) {
        return new ModerationDecisionCommand("msg-1", "curso-42", new ModerationDecisionCommand.Sender("student", null), candidate, Map.of(), List.of());
    }

    @Test
    void insultProducesBlock() {
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.classify(any())).thenReturn(
                Optional.of(ClassificationResult.block("OFFENSIVE", 0.9, "fake")));

        var decision = service.decideCandidate(command("sos un pelotudo"));

        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.BLOCK);
    }

    @Test
    void greetingProducesAllow() {
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.classify(any())).thenReturn(
                Optional.of(ClassificationResult.allow("fake")));

        var decision = service.decideCandidate(command("hola profe, cuando es la entrega?"));

        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.ALLOW);
    }

    /** Contract 1.2.0: decision_id is required on every verdict, ALLOW included. */
    @Test
    void allowCarriesADecisionId() {
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.classify(any())).thenReturn(Optional.of(ClassificationResult.allow("fake")));

        var decision = service.decideCandidate(command("hola profe"));

        assertThat(decision.getIncidentId()).isNotNull();
    }

    /** BAJA means "chat publishes": a flagged result under the MEDIA threshold is ALLOW, never BLOCK/BAJA. */
    @Test
    void flaggedBelowMediaThresholdIsAllowBaja() {
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.classify(any())).thenReturn(
                Optional.of(ClassificationResult.block("harassment", 0.3, "fake")));

        var decision = service.decideCandidate(command("che boludo"));

        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.ALLOW);
        assertThat(decision.getSeverity()).isEqualTo("BAJA");
    }

    @Test
    void repeatedKeyDoesNotCallTheClassifier() {
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.classify(any())).thenReturn(
                Optional.of(ClassificationResult.allow("fake")));

        service.decideCandidate(command("primer intento"));

        // El segundo intento con la misma clave recupera la decisión sin llamar al clasificador:
        // el router solo se invoca en el primer intento (1 vez), no en el segundo.
        var existing = mock(ModerationDecision.class);
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.of(existing));
        var again = service.decideCandidate(command("primer intento"));

        assertThat(again).isSameAs(existing);
        verify(router, org.mockito.Mockito.times(1)).classify(any());
    }

    @Test
    void noProviderProducesPending() {
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.classify(any())).thenReturn(Optional.empty());

        var decision = service.decideCandidate(command("sos un pelotudo"));

        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.PENDING);
    }

    @Test
    void candidateGoesRawWithItsContextApartSoTheAdapterLabelsItOnce() {
        var ctx = new ar.edu.utn.frc.tup.piv.llm.moderation.domain.ContextMessage(-2, "alumno-2", "dejá de molestar");
        var command = new ModerationDecisionCommand("msg-1", "curso-42", new ModerationDecisionCommand.Sender("student", null), "sos un pelotudo", Map.of(), List.of(ctx));

        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        java.util.concurrent.atomic.AtomicReference<ClassificationRequest> captured = new java.util.concurrent.atomic.AtomicReference<>();
        when(router.classify(any())).thenAnswer(inv -> {
            captured.set(inv.getArgument(0));
            return Optional.of(ClassificationResult.block("OFFENSIVE", 0.9, "fake"));
        });

        service.decideCandidate(command);

        // P3-1: the adapter (ClassifierInput) labels by position; labeling here too sent the context twice.
        assertThat(captured.get().candidate()).isEqualTo("sos un pelotudo");
        assertThat(captured.get().context()).containsExactly(ctx);
    }

    /** P3-2: must fail if the classification runs on the common pool (cores - 1 threads queue the candidates). */
    @Test
    void classificationRunsOnAVirtualThread() {
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        java.util.concurrent.atomic.AtomicBoolean virtual = new java.util.concurrent.atomic.AtomicBoolean();
        when(router.classify(any())).thenAnswer(inv -> {
            virtual.set(Thread.currentThread().isVirtual());
            return Optional.of(ClassificationResult.allow("fake"));
        });

        service.decideCandidate(command("hola"));

        assertThat(virtual).isTrue();
    }

    @Test
    void afterShutdownTheCandidateIsPendingNeverAllow() {
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());

        service.shutdown();
        ModerationDecision decision = service.decideCandidate(command("hola"));

        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.PENDING);
        verify(router, never()).classify(any());
    }

    @Test
    void slowClassifierProducesPendingNeverAllow() {
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.classify(any())).thenAnswer(inv -> {
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return Optional.of(ClassificationResult.allow("fake"));
        });

        // Timeout corto (100 ms) para que el clasificador lento no alcance a responder.
        ModerationCandidateDecisionService shortTimeout =
                new ModerationCandidateDecisionService(repository, queue, router, severity, 100);
        var decision = shortTimeout.decideCandidate(command("hola"));

        // Si venció el límite, NUNCA ALLOW: se degrada a PENDING (H-1).
        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.PENDING);
    }

    @Test
    void persistsBlockDecisionWithSeverityAndWithoutText() {
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.classify(any())).thenReturn(
                Optional.of(ClassificationResult.block("OFFENSIVE", 0.9, "fake")));

        var decision = service.decideCandidate(command("sos un pelotudo"));

        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.BLOCK);
        assertThat(decision.getSeverity()).isEqualTo("ALTA"); // score 0.9 >= alta 0.85

        var captor = org.mockito.ArgumentCaptor.forClass(ModerationDecision.class);
        verify(repository).insertIfAbsent(captor.capture(), any(), any(), org.mockito.ArgumentMatchers.isNull());
        assertThat(captor.getValue().getSeverity()).isEqualTo("ALTA");
    }

    @Test
    void pendingDegradationPersistsAndEnqueuesInSameTransaction() {
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.classify(any())).thenReturn(Optional.empty());

        var decision = service.decideCandidate(command("sos un pelotudo"));

        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.PENDING);

        // H06-03: además de persistir el PENDING, encola el candidato para re-moderar.
        var workCaptor = org.mockito.ArgumentCaptor.forClass(ar.edu.utn.frc.tup.piv.llm.moderation.domain.RemoderationWorkItem.class);
        verify(queue).enqueue(workCaptor.capture());
        assertThat(workCaptor.getValue().messageId()).isEqualTo("msg-1");
        assertThat(workCaptor.getValue().candidate()).isEqualTo("sos un pelotudo");
    }
}