package ar.edu.utn.frc.tup.piv.llm.application.service.copilot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseGoldenSetService;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.CalibrationBundleDraftService;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.CalibrationBundleDraftService.Created;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotException.Conflict;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotException.Expired;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotException.NotFound;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotException.Validation;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotException.Violation;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn.CopilotDraftJson;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillManagementService;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleViolation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStage;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.CaseStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.RehearsalState;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.ReviewStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.SkillsDecision;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchFixtures;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseInput;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetDetail;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetDetail.CaseItem;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillContentRejected;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillMarkdownSanitizer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Entrega del copiloto: validaciones, bundle v2, ensayo, DONE y reintento, con B3 y el store en fakes. */
class CopilotHandoffServiceTest {

  private static final UUID ORG = UUID.fromString("00000000-0000-4000-8000-0000000000a0");
  private static final UUID COURSE = UUID.fromString("00000000-0000-4000-8000-0000000000c0");
  private static final UUID SESSION = UUID.fromString("00000000-0000-4000-8000-0000000000e0");
  private static final UUID TEACHER = UUID.fromString("00000000-0000-4000-8000-0000000000d0");
  private static final UUID CHALLENGE = UUID.fromString("00000000-0000-4000-8000-0000000000c1");
  private static final UUID DRAFT = UUID.fromString("00000000-0000-4000-8000-0000000000b1");
  private static final UUID GOLDEN_SET = UUID.fromString("00000000-0000-4000-8000-0000000000b2");
  private static final Instant NOW = Instant.parse("2026-11-17T12:00:00Z");
  private static final CallerIdentity ACTOR = new CallerIdentity("bff", TEACHER, "req-entrega", null);
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final long REVISION = 7;

  private final CopilotSessionService sessions = mock(CopilotSessionService.class);
  private final CopilotSessionStore store = mock(CopilotSessionStore.class);
  private final CalibrationBundleDraftService drafts = mock(CalibrationBundleDraftService.class);
  private final CourseGoldenSetService goldenSets = mock(CourseGoldenSetService.class);
  private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
  private final CopilotHandoffService service =
      new CopilotHandoffService(sessions, store, drafts, goldenSets, clock);

  @Test
  void entregaCreaElBorradorPorB3EscribeElEnsayoYPasaLaSesionADone() {
    CopilotSession session = ready(REVISION);
    stub(session);
    when(drafts.create(eq(COURSE), any(), any(JsonNode.class), eq(ACTOR)))
        .thenReturn(new Created(DRAFT, UUID.randomUUID(), GOLDEN_SET, List.of(), List.of(), null));
    when(goldenSets.get(COURSE, GOLDEN_SET)).thenReturn(stored());
    when(store.applyTurnResult(any())).thenReturn(new CopilotSessionStore.ApplyOutcome.Applied(session, null));

    UUID id = service.handoff(COURSE, SESSION, REVISION, ACTOR);

    assertThat(id).isEqualTo(DRAFT);
    var bundle = ArgumentCaptor.forClass(JsonNode.class);
    UUID expectedKey = UUID.nameUUIDFromBytes(("copilot-handoff:" + SESSION + ":" + REVISION)
        .getBytes(StandardCharsets.UTF_8));
    verify(drafts).create(eq(COURSE), eq(expectedKey), bundle.capture(), eq(ACTOR));
    JsonNode sent = bundle.getValue();
    assertThat(sent.path("golden_cases").get(0).path("score_source").path("claridad").asText()).isEqualTo("TARGET");
    assertThat(sent.path("golden_cases").get(1).path("score_source").path("claridad").asText()).isEqualTo("TEACHER");
    assertThat(sent.path("golden_cases").get(1).path("score_source").path("autonomia").asText()).isEqualTo("TARGET");
    // El caso sin procedencia declarada se toma como del docente.
    assertThat(sent.path("golden_cases").get(2).path("score_source").path("claridad").asText()).isEqualTo("TEACHER");
    assertThat(sent.path("golden_cases").get(2).path("score_source").path("autonomia").asText()).isEqualTo("TEACHER");
    assertThat(session.bundleDraft().path("golden_cases").get(2).has("score_source")).isFalse();

    // Solo el ensayo vigente (DONE) se escribe; los casos 1 y 2 están salteados (el 1 conserva un ensayo viejo).
    var input = ArgumentCaptor.forClass(GoldenSetCaseInput.class);
    verify(goldenSets, times(1)).updateCase(eq(COURSE), eq(GOLDEN_SET), eq(caseId(0)), input.capture(), eq(ACTOR));
    assertThat(input.getValue().rehearsalScores().path("claridad").asInt()).isEqualTo(70);
    assertThat(input.getValue().rehearsalScores().has("autonomia")).isFalse();
    assertThat(input.getValue().rehearsalTeam().path("has_differences").asBoolean()).isTrue();
    assertThat(input.getValue().rehearsalTeam().path("dimensions").get(0).path("outcome").asText())
        .isEqualTo("DOUBT");
    assertThat(input.getValue().referenceScores()).isEqualTo(item(0).referenceScores());
    assertThat(input.getValue().scoreSources()).isEqualTo(item(0).scoreSources());

    var command = ArgumentCaptor.forClass(CopilotSessionStore.ApplyTurnResult.class);
    verify(store).applyTurnResult(command.capture());
    assertThat(command.getValue().stage()).isEqualTo(CopilotStage.DONE);
    assertThat(command.getValue().expectedRevision()).isEqualTo(REVISION);
    assertThat(command.getValue().bundleDraft()).isNull();
    assertThat(command.getValue().draftMeta().path("calibration_draft_id").asText()).isEqualTo(DRAFT.toString());
    assertThat(command.getValue().draftMeta().path("summary_approved").asBoolean()).isTrue();
  }

  @Test
  void conSkillsElegidasElBundleDeB3LlevaLaListaYConSkipVaSinSkills() {
    ObjectNode draft = CopilotPatchFixtures.completeDraft();
    var skills = draft.putArray("skills");
    skills.addObject().put("key", "pauta-de-catalogo");
    skills.addObject().put("name", "Guía en línea").put("markdown", "# Guía");
    var meta = new CopilotDraftMeta(doneCases(), SkillsDecision.USE, true, false, List.of());
    stub(session(CopilotStage.SUMMARY, REVISION, draft, CopilotDraftJson.toJson(meta, null, List.of())));
    when(drafts.create(any(), any(), any(JsonNode.class), any()))
        .thenReturn(new Created(DRAFT, UUID.randomUUID(), GOLDEN_SET, List.of(), List.of(), null));
    when(goldenSets.get(COURSE, GOLDEN_SET)).thenReturn(stored());
    when(store.applyTurnResult(any())).thenReturn(new CopilotSessionStore.ApplyOutcome.Applied(
        ready(REVISION), null));

    service.handoff(COURSE, SESSION, REVISION, ACTOR);

    var used = ArgumentCaptor.forClass(JsonNode.class);
    verify(drafts).create(any(), any(), used.capture(), any());
    assertThat(used.getValue().path("skills")).hasSize(2);
    assertThat(used.getValue().path("skills").get(0).path("key").asText()).isEqualTo("pauta-de-catalogo");
    assertThat(used.getValue().path("skills").get(1).path("name").asText()).isEqualTo("Guía en línea");

    // Con SKIP, aunque el borrador conserve skills, B3 recibe la lista vacía.
    var skip = new CopilotDraftMeta(doneCases(), SkillsDecision.SKIP, true, false, List.of());
    stub(session(CopilotStage.SUMMARY, REVISION, draft, CopilotDraftJson.toJson(skip, null, List.of())));
    service.handoff(COURSE, SESSION, REVISION, ACTOR);
    var skipped = ArgumentCaptor.forClass(JsonNode.class);
    verify(drafts, times(2)).create(any(), any(), skipped.capture(), any());
    assertThat(skipped.getAllValues().get(1).path("skills").isArray()).isTrue();
    assertThat(skipped.getAllValues().get(1).path("skills")).isEmpty();
    // El borrador de la sesión no se modifica.
    assertThat(draft.path("skills")).hasSize(2);
  }

  @Test
  void laDecisionInheritEnUnaSesionDeCursoEsUnErrorDeProgramacionYNoEntregaNada() {
    var inherit = new CopilotDraftMeta(doneCases(), SkillsDecision.INHERIT, true, false, List.of());
    stub(session(CopilotStage.SUMMARY, REVISION, CopilotPatchFixtures.completeDraft(),
        CopilotDraftJson.toJson(inherit, null, List.of())));

    assertThatThrownBy(() -> service.handoff(COURSE, SESSION, REVISION, ACTOR))
        .isInstanceOf(IllegalStateException.class).hasMessageContaining("INHERIT");
    verify(drafts, never()).create(any(), any(), any(), any());
    verify(store, never()).applyTurnResult(any());
  }

  @Test
  void sinEnsayoVigenteNoSeLeeNiSeEscribeElGoldenSet() {
    CopilotSession session = withMeta(ready(REVISION), meta(true, List.of(
        new CaseStatus(0, ReviewStatus.CONFIRMED, RehearsalState.SKIPPED, null),
        new CaseStatus(1, ReviewStatus.CONFIRMED, RehearsalState.SKIPPED, null),
        new CaseStatus(2, ReviewStatus.CONFIRMED, RehearsalState.SKIPPED, null))));
    stub(session);
    when(drafts.create(any(), any(), any(JsonNode.class), any()))
        .thenReturn(new Created(DRAFT, UUID.randomUUID(), GOLDEN_SET, List.of(), List.of(), null));
    when(store.applyTurnResult(any())).thenReturn(new CopilotSessionStore.ApplyOutcome.Applied(session, null));

    assertThat(service.handoff(COURSE, SESSION, REVISION, ACTOR)).isEqualTo(DRAFT);

    verify(goldenSets, never()).get(any(), any());
    verify(goldenSets, never()).updateCase(any(), any(), any(), any(), any());
  }

  @Test
  void unEnsayoDeUnIndiceQueB3NoCreoSeIgnora() {
    CopilotSession session = withMeta(ready(REVISION), meta(true, List.of(
        new CaseStatus(0, ReviewStatus.CONFIRMED, RehearsalState.DONE, Map.of("claridad", 70)),
        new CaseStatus(1, ReviewStatus.CONFIRMED, RehearsalState.SKIPPED, null),
        new CaseStatus(2, ReviewStatus.CONFIRMED, RehearsalState.SKIPPED, null),
        new CaseStatus(9, ReviewStatus.CONFIRMED, RehearsalState.DONE, Map.of("claridad", 10)))));
    stub(session);
    when(drafts.create(any(), any(), any(JsonNode.class), any()))
        .thenReturn(new Created(DRAFT, UUID.randomUUID(), GOLDEN_SET, List.of(), List.of(), null));
    when(goldenSets.get(COURSE, GOLDEN_SET)).thenReturn(stored());
    when(store.applyTurnResult(any())).thenReturn(new CopilotSessionStore.ApplyOutcome.Applied(session, null));

    service.handoff(COURSE, SESSION, REVISION, ACTOR);

    verify(goldenSets, times(1)).updateCase(any(), any(), any(), any(), any());
  }

  @Test
  void repetirLaEntregaDeUnaSesionDoneDevuelveElMismoBorradorSinCrearNada() {
    ObjectNode meta = CopilotDraftJson.toJson(meta(true, List.of()), null, List.of());
    meta.put("calibration_draft_id", DRAFT.toString());
    stub(session(CopilotStage.DONE, REVISION + 1, CopilotPatchFixtures.completeDraft(), meta));

    assertThat(service.handoff(COURSE, SESSION, REVISION, ACTOR)).isEqualTo(DRAFT);
    assertThat(service.handoff(COURSE, SESSION, REVISION + 1, ACTOR)).isEqualTo(DRAFT);

    verify(drafts, never()).create(any(), any(), any(), any());
    verify(goldenSets, never()).updateCase(any(), any(), any(), any(), any());
    verify(store, never()).applyTurnResult(any());
  }

  @Test
  void unaSesionDoneSinBorradorEsUnEstadoImposible() {
    stub(session(CopilotStage.DONE, REVISION, CopilotPatchFixtures.completeDraft(), MAPPER.createObjectNode()));

    assertThatThrownBy(() -> service.handoff(COURSE, SESSION, REVISION, ACTOR))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void conLaEtapaIncompletaResponde409ConLosRequisitosQueFaltan() {
    stub(withMeta(ready(REVISION), meta(false, doneCases())));

    assertThatThrownBy(() -> service.handoff(COURSE, SESSION, REVISION, ACTOR))
        .isInstanceOfSatisfying(Conflict.class, e -> {
          assertThat(e.code()).isEqualTo("COPILOT_STAGE_INCOMPLETE");
          assertThat(e.errors()).contains(new Violation("SUMMARY", "SUMMARY_APPROVED"));
        });
    verify(drafts, never()).create(any(), any(), any(), any());
    verify(store, never()).applyTurnResult(any());
  }

  // Cruce: aunque la sesión esté en SUMMARY con el resumen aprobado, una propuesta PENDING de FOCUS
  // (lo que propuso el modelo y el docente no aceptó) bloquea la entrega. Solo cuenta lo aplicado.
  @Test
  void unaPropuestaPendienteDeFocusBloqueaLaEntregaAunEstandoEnSummary() {
    CopilotSession ready = ready(REVISION);
    ObjectNode meta = (ObjectNode) ready.draftMeta().deepCopy();
    meta.putArray("pending_proposals").addObject().put("id", UUID.randomUUID().toString())
        .put("stage", "FOCUS").put("status", "PENDING");
    stub(session(CopilotStage.SUMMARY, REVISION, ready.bundleDraft(), meta));

    assertThatThrownBy(() -> service.handoff(COURSE, SESSION, REVISION, ACTOR))
        .isInstanceOfSatisfying(Conflict.class, e -> {
          assertThat(e.code()).isEqualTo("COPILOT_STAGE_INCOMPLETE");
          assertThat(e.errors()).extracting(Violation::code).contains("PROPOSAL_PENDING");
        });
    verify(drafts, never()).create(any(), any(), any(), any());
    verify(store, never()).applyTurnResult(any());
  }

  @Test
  void fueraDeSummaryNoSeEntregaAunConTodoCompleto() {
    stub(session(CopilotStage.REHEARSAL, REVISION, CopilotPatchFixtures.completeDraft(),
        CopilotDraftJson.toJson(meta(true, doneCases()), null, List.of())));

    assertThatThrownBy(() -> service.handoff(COURSE, SESSION, REVISION, ACTOR))
        .isInstanceOfSatisfying(Conflict.class, e -> assertThat(e.code()).isEqualTo("COPILOT_STAGE_INCOMPLETE"));
    verify(drafts, never()).create(any(), any(), any(), any());
  }

  @Test
  void conUnaRevisionVieja409ConLaVigente() {
    stub(ready(REVISION));

    assertThatThrownBy(() -> service.handoff(COURSE, SESSION, REVISION - 1, ACTOR))
        .isInstanceOfSatisfying(Conflict.class, e -> {
          assertThat(e.code()).isEqualTo("COPILOT_REVISION_CONFLICT");
          assertThat(e.currentRevision()).isEqualTo(REVISION);
        });
    verify(drafts, never()).create(any(), any(), any(), any());
  }

  @Test
  void sinRevisionEsUnaValidacion() {
    stub(ready(REVISION));

    assertThatThrownBy(() -> service.handoff(COURSE, SESSION, null, ACTOR)).isInstanceOf(Validation.class);
  }

  @Test
  void unTurnoEnCursoImpideLaEntrega() {
    stub(ready(REVISION));
    when(store.hasInFlightTurn(SESSION)).thenReturn(true);

    assertThatThrownBy(() -> service.handoff(COURSE, SESSION, REVISION, ACTOR))
        .isInstanceOfSatisfying(Conflict.class, e -> assertThat(e.code()).isEqualTo("COPILOT_TURN_IN_PROGRESS"));
  }

  @Test
  void unBundleQueB3RechazaDa422PorRutaYNoDejaLaSesionEnDone() {
    stub(ready(REVISION));
    when(drafts.create(any(), any(), any(JsonNode.class), any())).thenThrow(new InvalidRubricBundleException(
        InvalidRubricBundleException.INVALID, List.of(new BundleViolation("/dimensions/0/weight", "INVALID", "mal"))));

    assertThatThrownBy(() -> service.handoff(COURSE, SESSION, REVISION, ACTOR))
        .isInstanceOfSatisfying(InvalidRubricBundleException.class,
            e -> assertThat(e.violations()).extracting(BundleViolation::path).containsExactly("/dimensions/0/weight"));
    verify(store, never()).applyTurnResult(any());
    verify(goldenSets, never()).updateCase(any(), any(), any(), any(), any());
  }

  @Test
  void todoRechazoDeSkillsDeB3SaleComoBundleInvalidoEnSkillsYNoDejaNada() {
    stub(ready(REVISION));
    when(drafts.create(any(), any(), any(JsonNode.class), any()))
        .thenThrow(new SkillContentRejected(SkillMarkdownSanitizer.REJECTED, "EXTERNAL_LINK"))
        .thenThrow(new SkillContentRejected(SkillMarkdownSanitizer.TOO_LARGE, "MAX_BYTES"))
        .thenThrow(new SkillManagementService.SkillRequestInvalidException("nombre"))
        .thenThrow(new SkillManagementService.SkillVersionConflictException("clave"));

    for (String code : List.of("SKILL_CONTENT_REJECTED", "SKILL_CONTENT_TOO_LARGE", "SKILL_REQUEST_INVALID",
        "SKILL_VERSION_CONFLICT")) {
      assertThatThrownBy(() -> service.handoff(COURSE, SESSION, REVISION, ACTOR))
          .isInstanceOfSatisfying(InvalidRubricBundleException.class, e -> {
            assertThat(e.code()).isEqualTo(InvalidRubricBundleException.INVALID);
            assertThat(e.violations()).singleElement().satisfies(v -> {
              assertThat(v.path()).isEqualTo("/skills");
              assertThat(v.code()).isEqualTo(code);
            });
          });
    }
    verify(store, never()).applyTurnResult(any());
    verify(goldenSets, never()).updateCase(any(), any(), any(), any(), any());
  }

  @Test
  void laSkillDeCatalogoSinVersionPublicadaSigueSiendoElVeintidosQueArmaB3() {
    stub(ready(REVISION));
    CodedException noVersion = CatalogCodes.unprocessable("sin versión publicada", "skills",
        CatalogCodes.VALIDATION_INVALID_VALUE, Map.of("skill_key", "inexistente"));
    when(drafts.create(any(), any(), any(JsonNode.class), any())).thenThrow(noVersion);

    assertThatThrownBy(() -> service.handoff(COURSE, SESSION, REVISION, ACTOR)).isSameAs(noVersion);
    assertThat(noVersion.httpStatus()).isEqualTo(422);
    verify(store, never()).applyTurnResult(any());
  }

  @Test
  void laClaveReutilizadaConOtroCuerpoSePropagaComoCodigoDeCatalogo() {
    stub(ready(REVISION));
    when(drafts.create(any(), any(), any(JsonNode.class), any()))
        .thenThrow(new CodedException(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED, "otro bundle"));

    assertThatThrownBy(() -> service.handoff(COURSE, SESSION, REVISION, ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED));
  }

  // Sesión de desafío lista para entregar: borrador kind CHALLENGE con las dimensiones (las del curso si hereda
  // la rúbrica, las suyas si es propia), el contexto del desafío y la decisión de skills dada.
  private static CopilotSession challengeSession(boolean ownRubric, SkillsDecision skills) {
    ObjectNode draft = CopilotPatchFixtures.completeDraft();
    draft.put("kind", "CHALLENGE");
    draft.put("challenge_id", CHALLENGE.toString());
    draft.putObject("context").put("statement", "Implementá una lista enlazada");
    var meta = new CopilotDraftMeta(doneCases(), skills, true, ownRubric, List.of());
    return new CopilotSession(SESSION, ORG, COURSE, CHALLENGE, TEACHER, CopilotStage.SUMMARY, draft,
        CopilotDraftJson.toJson(meta, null, List.of()), REVISION, 0, NOW, NOW, NOW.plusSeconds(30L * 24 * 3600));
  }

  private JsonNode deliveredBundle(CopilotSession session) {
    stub(session);
    when(drafts.create(any(), any(), any(JsonNode.class), any()))
        .thenReturn(new Created(DRAFT, UUID.randomUUID(), GOLDEN_SET, List.of(), List.of(), CHALLENGE));
    when(goldenSets.get(COURSE, GOLDEN_SET)).thenReturn(stored());
    when(store.applyTurnResult(any())).thenReturn(new CopilotSessionStore.ApplyOutcome.Applied(session, null));
    assertThat(service.handoff(COURSE, SESSION, REVISION, ACTOR)).isEqualTo(DRAFT);
    var bundle = ArgumentCaptor.forClass(JsonNode.class);
    verify(drafts).create(eq(COURSE), any(), bundle.capture(), eq(ACTOR));
    return bundle.getValue();
  }

  @Test
  void unDesafioQueHeredaLaRubricaYLasSkillsVaSinDimensionsNiSkills() {
    JsonNode sent = deliveredBundle(challengeSession(false, SkillsDecision.INHERIT));

    assertThat(sent.path("kind").asText()).isEqualTo("CHALLENGE");
    assertThat(sent.path("challenge_id").asText()).isEqualTo(CHALLENGE.toString());
    assertThat(sent.path("context").path("statement").asText()).isEqualTo("Implementá una lista enlazada");
    assertThat(sent.has("dimensions")).isFalse();
    assertThat(sent.has("skills")).isFalse();
    assertThat(sent.path("golden_cases")).hasSize(3);
    assertThat(sent.path("golden_cases").get(0).path("score_source").path("claridad").asText()).isEqualTo("TEACHER");
  }

  @Test
  void unDesafioConRubricaPropiaVaConSusDimensions() {
    JsonNode sent = deliveredBundle(challengeSession(true, SkillsDecision.INHERIT));

    assertThat(sent.path("kind").asText()).isEqualTo("CHALLENGE");
    assertThat(sent.path("dimensions")).hasSize(2);
    assertThat(sent.has("skills")).isFalse();
  }

  @Test
  void unDesafioConSkillsElegidasLasReemplazaYConNingunaVaVacio() {
    CopilotSession used = challengeSession(false, SkillsDecision.USE);
    ((ObjectNode) used.bundleDraft()).putArray("skills").addObject().put("key", "pauta-de-catalogo");
    JsonNode sent = deliveredBundle(used);
    assertThat(sent.path("skills")).hasSize(1);
    assertThat(sent.path("skills").get(0).path("key").asText()).isEqualTo("pauta-de-catalogo");
    assertThat(sent.has("dimensions")).isFalse();
  }

  @Test
  void unDesafioSinSkillsEntregaLaListaVaciaYNoLasHereda() {
    CopilotSession none = challengeSession(false, SkillsDecision.SKIP);
    ((ObjectNode) none.bundleDraft()).putArray("skills").addObject().put("key", "sobrante");
    JsonNode sent = deliveredBundle(none);
    assertThat(sent.path("skills").isArray()).isTrue();
    assertThat(sent.path("skills")).isEmpty();
  }

  @Test
  void siElCursoNoTieneCalibracionActivaB3RechazaConSuRutaYNoQuedaNada() {
    stub(challengeSession(false, SkillsDecision.INHERIT));
    when(drafts.create(any(), any(), any(JsonNode.class), any())).thenThrow(new InvalidRubricBundleException(
        InvalidRubricBundleException.INVALID, List.of(new BundleViolation("/dimensions",
        "CHALLENGE_RUBRIC_NOT_INHERITABLE", "El curso no tiene una calibración activa"))));

    assertThatThrownBy(() -> service.handoff(COURSE, SESSION, REVISION, ACTOR))
        .isInstanceOfSatisfying(InvalidRubricBundleException.class, e -> {
          assertThat(e.violations()).hasSize(1);
          assertThat(e.violations().get(0).path()).isEqualTo("/dimensions");
          assertThat(e.violations().get(0).code()).isEqualTo("CHALLENGE_RUBRIC_NOT_INHERITABLE");
        });
    verify(store, never()).applyTurnResult(any());
    verify(goldenSets, never()).updateCase(any(), any(), any(), any(), any());
  }

  @Test
  void unaSesionConDesafioQueVolvioAlCursoSeEntregaComoCurso() {
    CopilotSession course = ready(REVISION);
    CopilotSession fromChallenge = new CopilotSession(course.id(), ORG, COURSE, UUID.randomUUID(), TEACHER,
        CopilotStage.SUMMARY, course.bundleDraft(), course.draftMeta(), REVISION, 0, NOW, NOW, NOW.plusSeconds(3600));
    JsonNode sent = deliveredBundle(fromChallenge);
    assertThat(sent.path("kind").asText()).isEqualTo("COURSE");
    assertThat(sent.path("dimensions")).isNotEmpty();
  }

  @Test
  void unaSesionAjenaOInexistenteEsNotFound() {
    when(sessions.owned(COURSE, SESSION, ACTOR)).thenThrow(new NotFound("COPILOT_SESSION_NOT_FOUND", "ajena"));

    assertThatThrownBy(() -> service.handoff(COURSE, SESSION, REVISION, ACTOR)).isInstanceOf(NotFound.class);
  }

  @Test
  void unaSesionAbandonadaEsNotFoundYUnaVencidaEsGone() {
    stub(session(CopilotStage.ABANDONED, REVISION, CopilotPatchFixtures.completeDraft(), MAPPER.createObjectNode()));
    assertThatThrownBy(() -> service.handoff(COURSE, SESSION, REVISION, ACTOR)).isInstanceOf(NotFound.class);

    CopilotSession ready = ready(REVISION);
    stub(new CopilotSession(ready.id(), ORG, COURSE, null, TEACHER, CopilotStage.SUMMARY, ready.bundleDraft(),
        ready.draftMeta(), REVISION, 0, NOW, NOW, NOW.minusSeconds(1)));
    assertThatThrownBy(() -> service.handoff(COURSE, SESSION, REVISION, ACTOR)).isInstanceOf(Expired.class);
  }

  @Test
  void siLaRevisionCambiaAlGuardarSeRevierteConConflictoOSesionPerdida() {
    CopilotSession session = ready(REVISION);
    stub(session);
    when(drafts.create(any(), any(), any(JsonNode.class), any()))
        .thenReturn(new Created(DRAFT, UUID.randomUUID(), GOLDEN_SET, List.of(), List.of(), null));
    when(goldenSets.get(COURSE, GOLDEN_SET)).thenReturn(stored());
    when(store.applyTurnResult(any()))
        .thenReturn(new CopilotSessionStore.ApplyOutcome.RevisionConflict(REVISION + 1))
        .thenReturn(new CopilotSessionStore.ApplyOutcome.NotFound());

    assertThatThrownBy(() -> service.handoff(COURSE, SESSION, REVISION, ACTOR))
        .isInstanceOfSatisfying(Conflict.class, e -> {
          assertThat(e.code()).isEqualTo("COPILOT_REVISION_CONFLICT");
          assertThat(e.currentRevision()).isEqualTo(REVISION + 1);
        });
    assertThatThrownBy(() -> service.handoff(COURSE, SESSION, REVISION, ACTOR)).isInstanceOf(NotFound.class);
  }

  private void stub(CopilotSession session) {
    when(sessions.owned(COURSE, SESSION, ACTOR)).thenReturn(session);
  }

  // Sesión en SUMMARY con el resumen aprobado: caso 0 ensayado, caso 1 salteado con un ensayo viejo y caso 2 salteado. El caso 0
  // es generado y intacto (TARGET), el 1 lo cambió el docente en claridad y el 2 no trae procedencia.
  private static ObjectNode teamRehearsal() {
    ObjectNode team = MAPPER.createObjectNode().put("has_differences", true);
    team.putArray("dimensions").addObject().put("key", "autonomia").put("outcome", "DOUBT");
    return team;
  }

  private static CopilotSession ready(long revision) {
    ObjectNode draft = CopilotPatchFixtures.completeDraft();
    JsonNode cases = draft.get("golden_cases");
    for (String key : List.of("claridad", "autonomia")) {
      ((ObjectNode) cases.get(0).get("score_source")).put(key, "TARGET");
    }
    ((ObjectNode) cases.get(1).get("score_source")).put("autonomia", "TARGET");
    ((ObjectNode) cases.get(2)).remove("score_source");
    return session(CopilotStage.SUMMARY, revision, draft, CopilotDraftJson.toJson(meta(true, List.of(
        new CaseStatus(0, ReviewStatus.CONFIRMED, RehearsalState.DONE, Map.of("claridad", 70),
            null, teamRehearsal()),
        new CaseStatus(1, ReviewStatus.CONFIRMED, RehearsalState.SKIPPED, Map.of("claridad", 5, "autonomia", 5)),
        new CaseStatus(2, ReviewStatus.CONFIRMED, RehearsalState.SKIPPED, null))), null, List.of()));
  }

  private static CopilotSession withMeta(CopilotSession session, CopilotDraftMeta meta) {
    return session(session.stage(), session.revision(), (ObjectNode) session.bundleDraft(),
        CopilotDraftJson.toJson(meta, null, List.of()));
  }

  private static List<CaseStatus> doneCases() {
    return List.of(
        new CaseStatus(0, ReviewStatus.CONFIRMED, RehearsalState.DONE, Map.of("claridad", 70)),
        new CaseStatus(1, ReviewStatus.CONFIRMED, RehearsalState.SKIPPED, null),
        new CaseStatus(2, ReviewStatus.CONFIRMED, RehearsalState.SKIPPED, null));
  }

  private static CopilotDraftMeta meta(boolean summaryApproved, List<CaseStatus> statuses) {
    return new CopilotDraftMeta(statuses, SkillsDecision.SKIP, summaryApproved, false, List.of());
  }

  private static CopilotSession session(CopilotStage stage, long revision, JsonNode bundle, JsonNode meta) {
    return new CopilotSession(SESSION, ORG, COURSE, null, TEACHER, stage, bundle, meta, revision, 0, NOW, NOW,
        NOW.plusSeconds(30L * 24 * 3600));
  }

  private static UUID caseId(int order) {
    return UUID.fromString("00000000-0000-4000-8000-00000000f00" + order);
  }

  // Golden set tal como lo deja B3: casos fuera de orden, para comprobar que el índice del borrador es el orden.
  private static GoldenSetDetail stored() {
    List<CaseItem> items = List.of(item(2), item(0), item(1));
    return new GoldenSetDetail(GOLDEN_SET, UUID.randomUUID(), "Golden set", 1, "DRAFT", null, items);
  }

  private static CaseItem item(int order) {
    ObjectNode scores = MAPPER.createObjectNode().put("claridad", 10 * order).put("autonomia", 20 * order);
    ObjectNode sources = MAPPER.createObjectNode().put("claridad", "TARGET").put("autonomia", "TEACHER");
    return new CaseItem(caseId(order), order, MAPPER.createArrayNode(), scores, null, MAPPER.createObjectNode(),
        TEACHER.toString(), "DRAFT", MAPPER.createObjectNode(), sources, null, null);
  }
}
