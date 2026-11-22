package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore.TurnInsert;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.EvaluatorAuthoringService;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn.CopilotDraftJson;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJob;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotAuthor;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStage;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurn;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnKind;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Validaciones, idempotencia y encolado de la generación y el ensayo de casos, con la cola y el store en fakes. */
class CopilotCaseServiceTest {

  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID TEACHER = UUID.randomUUID();
  private static final UUID SESSION = UUID.randomUUID();
  private static final Instant NOW = Instant.parse("2026-11-16T12:00:00Z");
  private static final UUID KEY = UUID.fromString("00000000-0000-4000-8000-00000000000a");
  private static final CallerIdentity ACTOR = new CallerIdentity("bff", TEACHER, "req-casos", null);

  private final ObjectMapper mapper = new ObjectMapper();
  private final CopilotSessionStore store = mock(CopilotSessionStore.class);
  private final EvaluatorAuthoringService queue = mock(EvaluatorAuthoringService.class);
  private final AuthoringJob job = mock(AuthoringJob.class);
  private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
  private final CopilotCaseService service = new CopilotCaseService(store, queue, mapper, clock);

  private CopilotSession session;

  @BeforeEach
  void defaults() {
    session = session(CopilotStage.CASES, bundle(0), 4, TEACHER);
    when(job.id()).thenReturn(UUID.fromString("00000000-0000-4000-8000-0000000000b1"));
    when(queue.submit(any(), any())).thenReturn(job);
    when(store.findTurn(any(), any(), any(), any())).thenReturn(Optional.empty());
    when(store.hasInFlightTurn(SESSION)).thenReturn(false);
    when(store.addTeacherTurn(any(), any(), any(), any())).thenAnswer(
        inv -> Optional.of(new TurnInsert(inv.getArgument(3), true)));
  }

  @Test
  void generateEncolaUnTurnoGenerateCasesConElPedidoYLaClaveDelDocente() {
    CopilotTurn turn = service.generate(session, 4, List.of(target(80, 30)), ACTOR, KEY);

    assertThat(turn.kind()).isEqualTo(CopilotTurnKind.GENERATE_CASES);
    assertThat(turn.status()).isEqualTo(CopilotTurnStatus.PENDING);
    assertThat(turn.phase()).isEqualTo("GENERATING_CASE");
    assertThat(turn.progress().path("current").asInt()).isZero();
    assertThat(turn.progress().path("total").asInt()).isEqualTo(1);
    assertThat(turn.author()).isEqualTo(CopilotAuthor.TEACHER);
    assertThat(turn.idempotencyKey()).isEqualTo(KEY.toString());
    assertThat(turn.jobId()).isEqualTo(job.id());
    var order = org.mockito.Mockito.inOrder(store, queue);
    order.verify(store).addTeacherTurn(any(), any(), any(), any());
    order.verify(queue).submit(any(), any());
    order.verify(store).attachJob(turn.id(), job.id());
    assertThat(turn.patch().get(0).path("op").asText()).isEqualTo("request_cases");
    assertThat(turn.patch().get(0).path("cases").get(0).path("targets").path("claridad").asInt()).isEqualTo(80);
    assertThat(submittedKind()).isEqualTo(AuthoringJobKind.COPILOT_TURN);
  }

  @Test
  void generateRechazaUnaEtapaDistintaDeCases() {
    session = session(CopilotStage.FOCUS, bundle(0), 4, TEACHER);

    assertRejected(() -> service.generate(session, 4, List.of(target(80, 30)), ACTOR, KEY),
        CopilotCaseService.VALIDATION);
  }

  @Test
  void generateRechazaCeroCasosYMasDeDoce() {
    assertRejected(() -> service.generate(session, 4, List.of(), ACTOR, KEY), CopilotCaseService.VALIDATION);
    // Decisión 13: hasta 12 por pedido; 13 se rechaza.
    List<Map<String, Integer>> thirteen = List.of(target(1, 1), target(2, 2), target(3, 3), target(4, 4),
        target(5, 5), target(6, 6), target(7, 7), target(8, 8), target(9, 9), target(10, 10), target(11, 11),
        target(12, 12), target(13, 13));
    assertRejected(() -> service.generate(session, 4, thirteen, ACTOR, KEY), CopilotCaseService.VALIDATION);
  }

  @Test
  void generateRechazaUnaClaveQueNoEstaEnElBorrador() {
    Map<String, Integer> unknown = Map.of("claridad", 80, "inventada", 30);

    assertRejected(() -> service.generate(session, 4, List.of(unknown), ACTOR, KEY), CopilotCaseService.VALIDATION);
  }

  @Test
  void generateRechazaUnaNotaFueraDeRango() {
    assertRejected(() -> service.generate(session, 4, List.of(target(101, 30)), ACTOR, KEY),
        CopilotCaseService.VALIDATION);
  }

  @Test
  void generateNoPasaDeDoceCasosEnElBorrador() {
    session = session(CopilotStage.CASES, bundle(11), 4, TEACHER);

    assertRejected(() -> service.generate(session, 4, List.of(target(80, 30), target(10, 10)), ACTOR, KEY),
        CopilotCaseService.VALIDATION);
  }

  @Test
  void generateRechazaUnaRevisionVieja() {
    assertThatThrownBy(() -> service.generate(session, 3, List.of(target(80, 30)), ACTOR, KEY))
        .isInstanceOfSatisfying(CopilotCaseException.class, rejected -> {
          assertThat(rejected.code()).isEqualTo(CopilotCaseService.REVISION_CONFLICT);
          assertThat(rejected.currentRevision()).isEqualTo(4L);
        });
  }

  @Test
  void unaSesionEntregadaNoAdmiteCasosNiEnsayo() {
    CopilotSession done = session(CopilotStage.DONE, bundle(3), 4, ACTOR.delegatedUserId());

    for (Runnable call : List.<Runnable>of(
        () -> service.generate(done, 4, List.of(target(80, 30)), ACTOR, KEY),
        () -> service.rehearse(done, 4, null, ACTOR, KEY))) {
      assertThatThrownBy(call::run).isInstanceOfSatisfying(CopilotCaseException.class, rejected -> {
        assertThat(rejected.code()).isEqualTo(CopilotCaseService.REVISION_CONFLICT);
        assertThat(rejected.currentRevision()).isEqualTo(4L);
      });
    }
  }

  @Test
  void generateRechazaCuandoYaHayUnTurnoEnCurso() {
    when(store.hasInFlightTurn(SESSION)).thenReturn(true);

    assertRejected(() -> service.generate(session, 4, List.of(target(80, 30)), ACTOR, KEY),
        CopilotCaseService.TURN_IN_PROGRESS);
  }

  @Test
  void generateDeOtroDocenteEsSesionNoEncontrada() {
    CallerIdentity other = new CallerIdentity("bff", UUID.randomUUID(), "req", null);

    assertRejected(() -> service.generate(session, 4, List.of(target(80, 30)), other, KEY),
        CopilotCaseService.SESSION_NOT_FOUND);
  }

  @Test
  void generateSinClaveDeIdempotenciaEsValidacion() {
    assertRejected(() -> service.generate(session, 4, List.of(target(80, 30)), ACTOR, null),
        CopilotCaseService.VALIDATION);
  }

  @Test
  void conLaMismaClaveDevuelveElTurnoExistenteSinEncolarOtro() {
    CopilotTurn existing = turn(CopilotTurnKind.GENERATE_CASES, CopilotTurnStatus.PENDING);
    when(store.findTurn(any(), any(), eq(SESSION), any())).thenReturn(Optional.of(existing));

    CopilotTurn turn = service.generate(session, 4, List.of(target(80, 30)), ACTOR, KEY);

    assertThat(turn).isEqualTo(existing);
    verify(queue, never()).submit(any(), any());
  }

  @Test
  void unTurnoFallidoConLaMismaClaveSeVuelveAEncolar() {
    CopilotTurn failed = turn(CopilotTurnKind.GENERATE_CASES, CopilotTurnStatus.FAILED);
    when(store.findTurn(any(), any(), eq(SESSION), any())).thenReturn(Optional.of(failed));
    when(store.requeueFailedTurn(any(), any(), any(), any(), any())).thenReturn(true);

    service.generate(session, 4, List.of(target(80, 30)), ACTOR, KEY);

    UUID jobId = job.id();
    verify(queue).submit(any(), any());
    verify(store).requeueFailedTurn(eq(TestOrganization.ID), eq(COURSE), eq(SESSION), eq(failed.id()), eq(jobId));
  }

  @Test
  void elReintentoDeUnTurnoFallidoPasaPorLosControlesDeUnPedidoNuevo() {
    CopilotTurn failed = turn(CopilotTurnKind.GENERATE_CASES, CopilotTurnStatus.FAILED);
    when(store.findTurn(any(), any(), eq(SESSION), any())).thenReturn(Optional.of(failed));

    // Revisión vieja: el borrador cambió desde que el docente lo vio.
    assertRejected(() -> service.generate(session, 3, List.of(target(80, 30)), ACTOR, KEY),
        CopilotCaseService.REVISION_CONFLICT);
    // Otro turno en curso en la sesión.
    when(store.hasInFlightTurn(SESSION)).thenReturn(true);
    assertRejected(() -> service.generate(session, 4, List.of(target(80, 30)), ACTOR, KEY),
        CopilotCaseService.TURN_IN_PROGRESS);
    assertRejected(() -> service.rehearse(session, 4, null, ACTOR, KEY), CopilotCaseService.TURN_IN_PROGRESS);
    when(store.hasInFlightTurn(SESSION)).thenReturn(false);
    // Sesión entregada o vencida.
    CopilotSession done = session(CopilotStage.DONE, bundle(3), 4, TEACHER);
    assertRejected(() -> service.generate(done, 4, List.of(target(80, 30)), ACTOR, KEY),
        CopilotCaseService.REVISION_CONFLICT);
    CopilotSession expired = new CopilotSession(SESSION, TestOrganization.ID, COURSE, null, TEACHER,
        CopilotStage.CASES, bundle(0), session.draftMeta(), 4, 2, NOW, NOW, NOW.minusSeconds(1));
    assertRejected(() -> service.generate(expired, 4, List.of(target(80, 30)), ACTOR, KEY),
        CopilotCaseService.SESSION_EXPIRED);

    verify(queue, never()).submit(any(), any());
    verify(store, never()).requeueFailedTurn(any(), any(), any(), any(), any());
  }

  @Test
  void elReintentoValidaSoloLosCasosQueFaltanContraElTopeDelBorrador() {
    JsonNode patch = CopilotCaseRequestPatch.build(mapper,
        List.of(target(80, 30), target(20, 90), target(50, 50), target(10, 10)));
    CopilotTurn failed = new CopilotTurn(UUID.fromString("00000000-0000-4000-8000-0000000000c1"), SESSION,
        TestOrganization.ID, COURSE, 3, CopilotAuthor.TEACHER, CopilotTurnKind.GENERATE_CASES, null, patch, null,
        null, CopilotTurnStatus.FAILED, "COPILOT_PROVIDER_UNAVAILABLE", null, null, null, job.id(), KEY.toString(),
        NOW, NOW);
    when(store.findTurn(any(), any(), eq(SESSION), any())).thenReturn(Optional.of(failed));
    when(store.requeueFailedTurn(any(), any(), any(), any(), any())).thenReturn(true);
    ObjectNode meta = CopilotDraftJson.toJson(CopilotDraftMeta.empty(), null, List.of());
    meta.putObject(CopilotDraftJson.GENERATED_BY_TURN).put(failed.id().toString(), 3);

    // Faltan 1 de 4: con 11 casos en el borrador entra justo en el tope de 12.
    CopilotSession fits = new CopilotSession(SESSION, TestOrganization.ID, COURSE, null, TEACHER,
        CopilotStage.CASES, bundle(11), meta, 4, 2, NOW, NOW, NOW.plusSeconds(86_400L));
    service.generate(fits, 4, List.of(), ACTOR, KEY);
    verify(queue).submit(any(), any());

    // Con 12 ya no entra ninguno más: el reintento se rechaza sin encolar.
    CopilotSession full = new CopilotSession(SESSION, TestOrganization.ID, COURSE, null, TEACHER,
        CopilotStage.CASES, bundle(12), meta, 4, 2, NOW, NOW, NOW.plusSeconds(86_400L));
    assertRejected(() -> service.generate(full, 4, List.of(), ACTOR, KEY), CopilotCaseService.VALIDATION);
    verify(queue).submit(any(), any());
  }

  @Test
  void unEnsayoFallidoConLaMismaClaveSeVuelveAEncolarSiPasaLosControles() {
    session = session(CopilotStage.CASES, bundle(2), 4, TEACHER);
    CopilotTurn failed = turn(CopilotTurnKind.REHEARSE, CopilotTurnStatus.FAILED);
    when(store.findTurn(any(), any(), eq(SESSION), any())).thenReturn(Optional.of(failed));
    when(store.requeueFailedTurn(any(), any(), any(), any(), any())).thenReturn(true);

    assertRejected(() -> service.rehearse(session, 3, null, ACTOR, KEY), CopilotCaseService.REVISION_CONFLICT);
    verify(queue, never()).submit(any(), any());

    service.rehearse(session, 4, null, ACTOR, KEY);
    UUID jobId = job.id();
    verify(store).requeueFailedTurn(eq(TestOrganization.ID), eq(COURSE), eq(SESSION), eq(failed.id()), eq(jobId));
  }

  @Test
  void rehearseRechazaUnCasoInexistenteOUnaEtapaSinCasos() {
    session = session(CopilotStage.CASES, bundle(2), 4, TEACHER);

    assertRejected(() -> service.rehearse(session, 4, 5, ACTOR, KEY), CopilotCaseService.VALIDATION);
    session = session(CopilotStage.FOCUS, bundle(2), 4, TEACHER);
    assertRejected(() -> service.rehearse(session, 4, null, ACTOR, KEY), CopilotCaseService.VALIDATION);
  }

  @Test
  void rehearseEncolaUnTurnoREHEARSEConElIndiceEnElFoco() {
    session = session(CopilotStage.CASES, bundle(2), 4, TEACHER);

    CopilotTurn turn = service.rehearse(session, 4, 1, ACTOR, KEY);

    assertThat(turn.kind()).isEqualTo(CopilotTurnKind.REHEARSE);
    assertThat(turn.focus()).isEqualTo("golden_cases[1]");
    assertThat(turn.phase()).isEqualTo("REHEARSING_CASE");
    assertThat(turn.progress().path("current").asInt()).isZero();
    assertThat(turn.progress().path("total").asInt()).isEqualTo(1);
  }

  @Test
  void rehearseDeTodosNoLLevaFoco() {
    session = session(CopilotStage.REHEARSAL, bundle(2), 4, TEACHER);

    CopilotTurn turn = service.rehearse(session, 4, null, ACTOR, KEY);

    assertThat(turn.kind()).isEqualTo(CopilotTurnKind.REHEARSE);
    assertThat(turn.focus()).isNull();
    assertThat(turn.phase()).isEqualTo("REHEARSING_CASE");
    assertThat(turn.progress().path("total").asInt()).isEqualTo(2);
  }

  @Test
  void generateDeVariosCasosFijaElTotalEnElProgreso() {
    CopilotTurn turn = service.generate(session, 4, List.of(target(80, 30), target(10, 10)), ACTOR, KEY);

    assertThat(turn.progress().path("total").asInt()).isEqualTo(2);
  }

  @Test
  void laGeneracionAutomaticaValidaContraElBorradorAplicado() {
    JsonNode applied = bundle(0);
    assertThat(service.canQueueGeneration(session, applied, List.of(target(80, 30)))).isTrue();
    assertThat(service.canQueueGeneration(session, applied, List.of(target(80, 30, 10)))).isFalse();
  }

  @Test
  void laGeneracionAutomaticaEncolaComoCopilotoSinClave() {
    CopilotTurn turn = service.queueGeneration(session, bundle(0), List.of(target(80, 30)));

    assertThat(turn.author()).isEqualTo(CopilotAuthor.COPILOT);
    assertThat(turn.idempotencyKey()).isNull();
    assertThat(turn.kind()).isEqualTo(CopilotTurnKind.GENERATE_CASES);
  }

  private AuthoringJobKind submittedKind() {
    ArgumentCaptor<EvaluatorAuthoringService.Submission> captor =
        ArgumentCaptor.forClass(EvaluatorAuthoringService.Submission.class);
    verify(queue).submit(captor.capture(), any());
    return captor.getValue().kind();
  }

  private void assertRejected(Runnable call, String code) {
    assertThatThrownBy(call::run).isInstanceOfSatisfying(CopilotCaseException.class,
        rejected -> assertThat(rejected.code()).isEqualTo(code));
  }

  private static Map<String, Integer> target(int claridad, int autonomia) {
    return Map.of("claridad", claridad, "autonomia", autonomia);
  }

  private static Map<String, Integer> target(int claridad, int autonomia, int extra) {
    return Map.of("claridad", claridad, "autonomia", autonomia, "extra", extra);
  }

  private CopilotSession session(CopilotStage stage, JsonNode bundleDraft, long revision, UUID owner) {
    return new CopilotSession(SESSION, TestOrganization.ID, COURSE, UUID.randomUUID(), owner, stage, bundleDraft,
        CopilotDraftJson.toJson(CopilotDraftMeta.empty(), null, List.of()), revision, 2, NOW, NOW,
        NOW.plusSeconds(86_400L * 30));
  }

  private CopilotTurn turn(CopilotTurnKind kind, CopilotTurnStatus status) {
    return new CopilotTurn(UUID.fromString("00000000-0000-4000-8000-0000000000c1"), SESSION, TestOrganization.ID,
        COURSE, 3, CopilotAuthor.TEACHER, kind, null, null, null, null, status, "COPILOT_PROVIDER_UNAVAILABLE", null,
        null, null, job.id(), KEY.toString(), NOW, NOW);
  }

  /** Borrador con dos dimensiones y {@code cases} casos (solo cuenta el largo de golden_cases). */
  private ObjectNode bundle(int cases) {
    ObjectNode bundle = mapper.createObjectNode();
    bundle.put("schema_version", 2);
    bundle.put("kind", "COURSE");
    var dimensions = bundle.putArray("dimensions");
    dimensions.addObject().put("key", "claridad").put("name", "Claridad").put("weight", 60)
        .put("description", "Explica con claridad.");
    dimensions.addObject().put("key", "autonomia").put("name", "Autonomía").put("weight", 40)
        .put("description", "Trabaja solo.");
    var golden = bundle.putArray("golden_cases");
    for (int i = 0; i < cases; i++) {
      golden.addObject().put("reference_scores", "x");
    }
    return bundle;
  }
}
