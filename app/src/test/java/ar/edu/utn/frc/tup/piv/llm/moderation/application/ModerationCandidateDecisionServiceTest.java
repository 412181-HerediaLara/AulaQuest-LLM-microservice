package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ModerationDecisionCommand;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.FallbackVerdict;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionEnum;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RoundRobinModerationRouter;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RoundRobinModerationRouter.Routing;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityThresholds;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.FallbackModerationPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationDecisionRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationEventPublisherPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationRemoderationQueuePort;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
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
            new ModerationCandidateDecisionService(repository, queue, router);

    @BeforeEach
    void setUp() {
        // La persistencia idempotente devuelve la decisión dada (H03-04).
        when(repository.insertIfAbsent(any(), any(), any(), any()))
                .thenAnswer(inv -> inv.getArgument(0));
    }

    private ModerationDecisionCommand command(String candidate) {
        return new ModerationDecisionCommand("msg-1", "curso-42", new ModerationDecisionCommand.Sender("student", null), candidate, Map.of(), List.of());
    }

    private ModerationDecisionCommand command(UUID courseId, String candidate) {
        return new ModerationDecisionCommand("msg-1", courseId.toString(), new ModerationDecisionCommand.Sender("student", null), candidate, Map.of(), List.of());
    }

    @Test
    void insultProducesBlock() {
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.route(any())).thenReturn(
                new Routing(severity.assess(ClassificationResult.block("OFFENSIVE", 0.9, "fake")), false));

        var decision = service.decideCandidate(command("sos un pelotudo"));

        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.BLOCK);
    }

    @Test
    void greetingProducesAllow() {
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.route(any())).thenReturn(
                new Routing(severity.assess(ClassificationResult.allow("fake")), false));

        var decision = service.decideCandidate(command("hola profe, cuando es la entrega?"));

        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.ALLOW);
    }

    /** Contract 1.2.0: decision_id is required on every verdict, ALLOW included. */
    @Test
    void allowCarriesADecisionId() {
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.route(any())).thenReturn(new Routing(severity.assess(ClassificationResult.allow("fake")), false));

        var decision = service.decideCandidate(command("hola profe"));

        assertThat(decision.getIncidentId()).isNotNull();
    }

    /** BAJA means "chat publishes": a flagged result under the MEDIA threshold is ALLOW, never BLOCK/BAJA. */
    @Test
    void flaggedBelowMediaThresholdIsAllowBaja() {
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.route(any())).thenReturn(
                new Routing(severity.assess(ClassificationResult.block("harassment", 0.3, "fake")), false));

        var decision = service.decideCandidate(command("che boludo"));

        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.ALLOW);
        assertThat(decision.getSeverity()).isEqualTo("BAJA");
    }

    @Test
    void repeatedKeyDoesNotCallTheClassifier() {
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.route(any())).thenReturn(
                new Routing(severity.assess(ClassificationResult.allow("fake")), false));

        service.decideCandidate(command("primer intento"));

        // El segundo intento con la misma clave recupera la decisión sin llamar al clasificador:
        // el router solo se invoca en el primer intento (1 vez), no en el segundo.
        var existing = mock(ModerationDecision.class);
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.of(existing));
        var again = service.decideCandidate(command("primer intento"));

        assertThat(again).isSameAs(existing);
        verify(router, org.mockito.Mockito.times(1)).route(any());
    }

    @Test
    void noProviderProducesPending() {
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.route(any())).thenReturn(Routing.UNANSWERED);

        var decision = service.decideCandidate(command("sos un pelotudo"));

        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.PENDING);
    }

    @Test
    void candidateGoesRawWithItsContextApartSoTheAdapterLabelsItOnce() {
        var ctx = new ar.edu.utn.frc.tup.piv.llm.moderation.domain.ContextMessage(-2, "alumno-2", "dejá de molestar");
        var command = new ModerationDecisionCommand("msg-1", "curso-42", new ModerationDecisionCommand.Sender("student", null), "sos un pelotudo", Map.of(), List.of(ctx));

        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        java.util.concurrent.atomic.AtomicReference<ClassificationRequest> captured = new java.util.concurrent.atomic.AtomicReference<>();
        when(router.route(any())).thenAnswer(inv -> {
            captured.set(inv.getArgument(0));
            return new Routing(severity.assess(ClassificationResult.block("OFFENSIVE", 0.9, "fake")), false);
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
        when(router.route(any())).thenAnswer(inv -> {
            virtual.set(Thread.currentThread().isVirtual());
            return new Routing(severity.assess(ClassificationResult.allow("fake")), false);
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
        verify(router, never()).route(any());
    }

    @Test
    void slowClassifierProducesPendingNeverAllow() {
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.route(any())).thenAnswer(inv -> {
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return new Routing(severity.assess(ClassificationResult.allow("fake")), false);
        });

        // Timeout corto (100 ms) para que el clasificador lento no alcance a responder.
        ModerationCandidateDecisionService shortTimeout =
                new ModerationCandidateDecisionService(repository, queue, router, 100);
        var decision = shortTimeout.decideCandidate(command("hola"));

        // Si venció el límite, NUNCA ALLOW: se degrada a PENDING (H-1).
        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.PENDING);
    }

    @Test
    void persistsBlockDecisionWithSeverityAndWithoutText() {
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.route(any())).thenReturn(
                new Routing(severity.assess(ClassificationResult.block("OFFENSIVE", 0.9, "fake")), false));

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
        when(router.route(any())).thenReturn(Routing.UNANSWERED);

        var decision = service.decideCandidate(command("sos un pelotudo"));

        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.PENDING);

        // H06-03: además de persistir el PENDING, encola el candidato para re-moderar.
        var workCaptor = org.mockito.ArgumentCaptor.forClass(ar.edu.utn.frc.tup.piv.llm.moderation.domain.RemoderationWorkItem.class);
        verify(queue).enqueue(workCaptor.capture(), eq(0));
        assertThat(workCaptor.getValue().messageId()).isEqualTo("msg-1");
        assertThat(workCaptor.getValue().candidate()).isEqualTo("sos un pelotudo");
    }

    /** Otro hilo ya dejó un veredicto para la clave: el PENDING propio no se encola. */
    @Test
    void doesNotEnqueueWhenAnotherThreadAlreadyLeftAVerdict() {
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.route(any())).thenReturn(Routing.UNANSWERED);
        ModerationDecision verdictFromOtherThread = ModerationDecision.verdict(
                "msg-1", "fake", 10, "h", new ModerationDecision.Outcome(ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity.ALTA, null));
        when(repository.insertIfAbsent(any(), any(), any(), any())).thenReturn(verdictFromOtherThread);

        var decision = service.decideCandidate(command("hola"));

        assertThat(decision).isSameAs(verdictFromOtherThread);
        verify(queue, never()).enqueue(any(), anyInt());
    }

    /** Un fallo del router (no un timeout) también degrada a PENDING, nunca ALLOW. */
    @Test
    void routerFailureProducesPendingNeverAllow() {
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.route(any())).thenThrow(new IllegalStateException("boom"));

        var decision = service.decideCandidate(command("hola"));

        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.PENDING);
        verify(queue).enqueue(any(), eq(0));
    }

    /** Al vencer el límite se interrumpe la clasificación para no seguir gastando cuota. */
    @Test
    void timeoutInterruptsTheRunningClassification() throws Exception {
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        java.util.concurrent.CountDownLatch interrupted = new java.util.concurrent.CountDownLatch(1);
        when(router.route(any())).thenAnswer(inv -> {
            try {
                Thread.sleep(5_000);
            } catch (InterruptedException e) {
                interrupted.countDown();
            }
            return Routing.UNANSWERED;
        });

        new ModerationCandidateDecisionService(repository, queue, router, 50)
                .decideCandidate(command("hola"));

        assertThat(interrupted.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
    }

    /** content_hash es SHA-256 hexadecimal (64 caracteres), nunca el texto. */
    @Test
    void contentHashIsSha256Hex() {
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.route(any())).thenReturn(new Routing(severity.assess(ClassificationResult.allow("fake")), false));

        var decision = service.decideCandidate(command("hola profe"));

        assertThat(decision.getContentHash()).matches("[0-9a-f]{64}");
    }

    private static ModerationDecision stored(String candidate) {
        // Una decisión 1.2.x guarda el SHA-256 del candidato.
        return ModerationDecision.verdict("msg-1", "fake", 5, sha256(candidate),
                new ModerationDecision.Outcome(ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity.BAJA, null));
    }

    private static String sha256(String text) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Misma clave con otro candidato: 422, sin llamar al proveedor ni heredar el veredicto. */
    @Test
    void sameKeyWithADifferentCandidateIsRejected() {
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.of(stored("texto original")));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.decideCandidate(command("texto editado")))
                .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.application.exception.IdempotencyKeyReusedException.class);
        verify(router, never()).route(any());
    }

    @Test
    void sameKeyWithTheSameCandidateReturnsTheStoredDecision() {
        ModerationDecision previous = stored("texto original");
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.of(previous));

        assertThat(service.decideCandidate(command("texto original"))).isSameAs(previous);
        verify(router, never()).route(any());
    }

    /** Un PENDING v1.1 guarda un hash de 32 bits: no hay con qué comparar y se devuelve tal cual. */
    @Test
    void aV11PendingWithAShortHashIsReturnedAsIs() {
        ModerationDecision legacyPending = ModerationDecision.pending("msg-1", "ENGINE_UNAVAILABLE", "none", 1, "1a2b3c4d");
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.of(legacyPending));

        assertThat(service.decideCandidate(command("cualquier texto"))).isSameAs(legacyPending);
        verify(router, never()).route(any());
    }

    /** Un veredicto v1.1 (sin severidad) no cumple el contrato 1.2.x: se reclasifica y se reemplaza. */
    @Test
    void aV11VerdictWithoutSeverityIsReclassifiedAndReplaced() {
        ModerationDecision legacy = new ModerationDecision("msg-1", ModerationDecisionEnum.ALLOW,
                new ModerationDecision.ClassifierRun("CLEAN", "det", 3), null, "1a2b3c4d");
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.of(legacy));
        when(router.route(any())).thenReturn(new Routing(severity.assess(ClassificationResult.block("OFFENSIVE", 0.9, "fake")), false));
        when(repository.replaceLatest(any(), any(), any(), any())).thenAnswer(inv -> inv.getArgument(0));

        var decision = service.decideCandidate(command("sos un pelotudo"));

        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.BLOCK);
        assertThat(decision.getSeverity()).isEqualTo("ALTA");
        verify(repository).replaceLatest(any(), any(), any(), any());
        verify(repository, never()).insertIfAbsent(any(), any(), any(), any());
    }

    @Test
    void aV11VerdictReclassifiedWithoutProviderStaysPendingAndIsReplaced() {
        ModerationDecision legacy = new ModerationDecision("msg-1", ModerationDecisionEnum.ALLOW,
                new ModerationDecision.ClassifierRun("CLEAN", "det", 3), null, "1a2b3c4d");
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.of(legacy));
        when(router.route(any())).thenReturn(Routing.UNANSWERED);
        when(repository.replaceLatest(any(), any(), any(), any())).thenAnswer(inv -> inv.getArgument(0));

        var decision = service.decideCandidate(command("hola"));

        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.PENDING);
        verify(repository).replaceLatest(any(), any(), any(), any());
        verify(queue).enqueue(any(), eq(0));
    }

    /**
     * Must fail if a historical BLOCK is reclassified: a lenient provider would turn it into an ALLOW with no
     * person involved. It stays BLOCK (minimum blocking severity), is not saved again and does not call the provider.
     */
    @Test
    void aV11BlockIsNeverLoosened() {
        ModerationDecision legacy = new ModerationDecision("msg-1", ModerationDecisionEnum.BLOCK,
                new ModerationDecision.ClassifierRun("OFFENSIVE", "det", 3), java.util.UUID.randomUUID(), "1a2b3c4d");
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.of(legacy));

        var decision = service.decideCandidate(command("hola, ahora inocente"));

        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.BLOCK);
        assertThat(decision.getSeverity()).isEqualTo("MEDIA");
        assertThat(decision.getIncidentId()).isEqualTo(legacy.getIncidentId());
        verify(router, never()).route(any());
        verify(repository, never()).replaceLatest(any(), any(), any(), any());
        verify(repository, never()).insertIfAbsent(any(), any(), any(), any());
    }

    /**
     * Must fail if the race is not checked: two requests with the same key and different candidates both pass the
     * first lookup; the loser would get the winner's verdict for text it never sent.
     */
    @Test
    void aConcurrentRequestWithADifferentCandidateIsRejectedAfterSaving() {
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.route(any())).thenReturn(new Routing(severity.assess(ClassificationResult.allow("fake")), false));
        when(repository.insertIfAbsent(any(), any(), any(), any())).thenReturn(stored("texto del otro pedido"));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.decideCandidate(command("mi texto")))
                .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.application.exception.IdempotencyKeyReusedException.class);
    }

    @Test
    void aConcurrentRequestWithTheSameCandidateGetsTheWinnersDecision() {
        ModerationDecision winner = stored("mi texto");
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.route(any())).thenReturn(new Routing(severity.assess(ClassificationResult.allow("fake")), false));
        when(repository.insertIfAbsent(any(), any(), any(), any())).thenReturn(winner);

        assertThat(service.decideCandidate(command("mi texto"))).isSameAs(winner);
    }

    // MOD-H14: respaldo sin IA, solo cuando ningún proveedor respondió.

    private final FallbackModerationPort fallback = mock(FallbackModerationPort.class);
    private final ModerationCandidateDecisionService withFallback =
            new ModerationCandidateDecisionService(repository, queue, router, 800, fallback);

    private void noProviderAndFallbackSays(FallbackVerdict verdict) {
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.route(any())).thenReturn(Routing.UNANSWERED);
        when(fallback.evaluate(any())).thenReturn(verdict);
    }

    @Test
    void noProviderAndThreatBlocksHigh() {
        noProviderAndFallbackSays(FallbackVerdict.THREAT);

        var decision = withFallback.decideCandidate(command("te voy a matar"));

        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.BLOCK);
        assertThat(decision.getSeverity()).isEqualTo("ALTA");
        assertThat(decision.getCategory()).isEqualTo("THREAT");
        assertThat(decision.getClassifierUsed()).isEqualTo("deterministic");
        verify(queue, never()).enqueue(any(), anyInt());
    }

    @Test
    void noProviderAndInsultBlocksMedium() {
        noProviderAndFallbackSays(FallbackVerdict.INSULT);

        var decision = withFallback.decideCandidate(command("sos un forro"));

        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.BLOCK);
        assertThat(decision.getSeverity()).isEqualTo("MEDIA");
        assertThat(decision.getCategory()).isEqualTo("OFFENSIVE");
        assertThat(decision.getClassifierUsed()).isEqualTo("deterministic");
    }

    @Test
    void noProviderAndSelfHarmIsPendingFirstInQueue() {
        noProviderAndFallbackSays(FallbackVerdict.SELF_HARM);

        var decision = withFallback.decideCandidate(command("me quiero matar"));

        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.PENDING);
        assertThat(decision.getCategory()).isNull();
        verify(queue).enqueue(any(), eq(1));
    }

    @Test
    void selfHarmCarriesCategoryWhenAlertIsOn() {
        noProviderAndFallbackSays(FallbackVerdict.SELF_HARM);
        when(fallback.alertsSelfHarm()).thenReturn(true);

        var decision = withFallback.decideCandidate(command("me quiero matar"));

        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.PENDING);
        assertThat(decision.getCategory()).isEqualTo("SELF_HARM");
    }

    @Test
    void noProviderAndNothingClearStaysPending() {
        noProviderAndFallbackSays(FallbackVerdict.NONE);

        var decision = withFallback.decideCandidate(command("dejá de molestar"));

        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.PENDING);
        assertThat(decision.getCategory()).isNull();
        verify(queue).enqueue(any(), eq(0));
    }

    @Test
    void timeoutAlsoUsesTheFallback() {
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.route(any())).thenAnswer(inv -> {
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return new Routing(severity.assess(ClassificationResult.allow("fake")), false);
        });
        when(fallback.evaluate(any())).thenReturn(FallbackVerdict.THREAT);

        var decision = new ModerationCandidateDecisionService(repository, queue, router, 50, fallback)
                .decideCandidate(command("te voy a matar"));

        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.BLOCK);
        assertThat(decision.getSeverity()).isEqualTo("ALTA");
    }

    // 1B / 2A: sin cuota (IA fuera de servicio) decide el determinista al toque.

    private final ModerationEventPublisherPort publisher = mock(ModerationEventPublisherPort.class);
    private final io.micrometer.core.instrument.simple.SimpleMeterRegistry meters =
            new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
    private final ModerationCandidateDecisionService withNotices = new ModerationCandidateDecisionService(
            repository, queue, router, 800, fallback);

    private ModerationCandidateDecisionService outOfServiceAndFallbackSays(FallbackVerdict verdict) {
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.route(any())).thenReturn(Routing.OUT_OF_SERVICE);
        when(fallback.evaluate(any())).thenReturn(verdict);
        when(fallback.active()).thenReturn(true);
        withNotices.setNoAiSupport(null, new ModerationMetricsService(null, meters));
        withNotices.setExpiredNotices(publisher);
        return withNotices;
    }

    @Test
    void anAllowWithoutQuotaIsCountedApartFromCoursesWithoutAi() {
        outOfServiceAndFallbackSays(FallbackVerdict.NONE).decideCandidate(command("dejá de molestar"));

        assertThat(meters.get(ModerationMetricsService.UNVERIFIED_OUTAGE_COUNTER).counter().count()).isEqualTo(1.0);
        assertThat(meters.find(ModerationMetricsService.UNVERIFIED_NO_AI_COUNTER).counter()).isNull();
    }

    @Test
    void aRetryOfASelfHarmAlreadyPendingDoesNotSendASecondExpired() {
        var service = outOfServiceAndFallbackSays(FallbackVerdict.SELF_HARM);
        ModerationDecision stored = ModerationDecision.pending("msg-1", "ENGINE_UNAVAILABLE", "none", 0L, "h");
        // Otra request con la misma clave ganó la carrera: persist devuelve su fila, no la nuestra.
        when(repository.insertIfAbsent(any(), any(), any(), any())).thenReturn(stored);

        var decision = service.decideCandidate(command("me quiero matar"));

        assertThat(decision.getIncidentId()).isEqualTo(stored.getIncidentId());
        verify(publisher, never()).publishDecisionExpired(any());
    }

    @Test
    void outOfServiceWithTheDetectorsOffNeverPublishesAndWaitsInTheQueue() {
        var service = outOfServiceAndFallbackSays(FallbackVerdict.NONE);
        when(fallback.active()).thenReturn(false);

        var decision = service.decideCandidate(command("dejá de molestar"));

        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.PENDING);
        verify(queue).enqueue(any(), eq(0));
    }

    @Test
    void aBlipKeepsTheMessagePendingForTheQueueEvenWithTheDetectorsOn() {
        noProviderAndFallbackSays(FallbackVerdict.NONE);
        when(fallback.active()).thenReturn(true);

        var decision = withFallback.decideCandidate(command("dejá de molestar"));

        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.PENDING);
        verify(queue).enqueue(any(), eq(0));
    }

    @Test
    void outOfServiceAndNothingClearIsPublishedDeterministically() {
        var decision = outOfServiceAndFallbackSays(FallbackVerdict.NONE).decideCandidate(command("dejá de molestar"));

        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.ALLOW);
        assertThat(decision.getSeverity()).isEqualTo("BAJA");
        assertThat(decision.getClassifierUsed()).isEqualTo("deterministic");
        verify(queue, never()).enqueue(any(), anyInt());
        verify(publisher, never()).publishDecisionExpired(any());
    }

    @Test
    void outOfServiceAndInsultBlocksWithoutQueueing() {
        var decision = outOfServiceAndFallbackSays(FallbackVerdict.INSULT).decideCandidate(command("sos un forro"));

        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.BLOCK);
        assertThat(decision.getSeverity()).isEqualTo("MEDIA");
        verify(queue, never()).enqueue(any(), anyInt());
    }

    @Test
    void outOfServiceAndSelfHarmGoesToTheTeacherAtOnce() {
        var service = outOfServiceAndFallbackSays(FallbackVerdict.SELF_HARM);
        when(fallback.alertsSelfHarm()).thenReturn(true);
        var pending = new java.util.concurrent.atomic.AtomicReference<ModerationDecision>();
        when(repository.insertIfAbsent(any(), any(), any(), any())).thenAnswer(inv -> {
            pending.set(inv.getArgument(0));
            return inv.getArgument(0);
        });
        when(repository.findLatestByKey("msg-1")).thenAnswer(inv -> Optional.ofNullable(pending.get()));

        var decision = service.decideCandidate(command("me quiero matar"));

        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.PENDING);
        assertThat(decision.getCategory()).isEqualTo("SELF_HARM");
        verify(queue, never()).enqueue(any(), anyInt());
        verify(publisher).publishDecisionExpired(any());
    }

    @Test
    void fallbackIsNotConsultedWhenAProviderAnswers() {
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.route(any())).thenReturn(new Routing(severity.assess(ClassificationResult.allow("fake")), false));

        var decision = withFallback.decideCandidate(command("sos un forro"));

        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.ALLOW);
        verify(fallback, never()).evaluate(any());
    }

    // Curso sin IA vs UNKNOWN: ambos deciden determinista, pero el motivo se audita distinto.

    private ModerationCandidateDecisionService courseInMode(CourseAiMode mode) {
        CourseAiGuard guard = mock(CourseAiGuard.class);
        when(guard.modeOf(any())).thenReturn(mode);
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(fallback.evaluate(any())).thenReturn(FallbackVerdict.NONE);
        withNotices.setNoAiSupport(guard, new ModerationMetricsService(null, meters));
        return withNotices;
    }

    @Test
    void aCourseWithoutAiRecordsNoAiAsDegradationReason() {
        var decision = courseInMode(CourseAiMode.NO_AI)
                .decideCandidate(command(UUID.randomUUID(), "dejá de molestar"));

        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.ALLOW);
        assertThat(decision.getClassifierUsed()).isEqualTo("deterministic");
        assertThat(decision.getDegradationReason()).isEqualTo("NO_AI");
        verify(router, never()).route(any());
    }

    @Test
    void anUnknownCourseKeepsTheDetectorsAndRecordsUnknownAsReason() {
        var decision = courseInMode(CourseAiMode.UNKNOWN)
                .decideCandidate(command(UUID.randomUUID(), "dejá de molestar"));

        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.ALLOW);
        assertThat(decision.getClassifierUsed()).isEqualTo("deterministic");
        assertThat(decision.getDegradationReason()).isEqualTo("UNKNOWN");
        verify(router, never()).route(any());
    }

    @Test
    void aCourseWithoutAiBlocksHateWithoutCallingAModel() {
        var service = courseInMode(CourseAiMode.NO_AI);
        when(fallback.evaluate(any())).thenReturn(FallbackVerdict.HATE);

        var decision = service.decideCandidate(
                command(UUID.randomUUID(), "los negros son una plaga"));

        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.BLOCK);
        assertThat(decision.getSeverity()).isEqualTo("ALTA");
        assertThat(decision.getCategory()).isEqualTo("OFFENSIVE");
        assertThat(decision.getClassifierUsed()).isEqualTo("deterministic");
        assertThat(decision.getDegradationReason()).isEqualTo("NO_AI");
        verify(router, never()).route(any());
    }
}
