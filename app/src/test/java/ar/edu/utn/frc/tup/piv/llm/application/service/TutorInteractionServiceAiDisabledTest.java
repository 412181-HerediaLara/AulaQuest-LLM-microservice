package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TutorInteractionAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Conversation;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.ConversationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.MessageRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;

/**
 * Pruebas unitarias de corte de curso sin IA en {@link TutorInteractionService} (AC-5, FR-010).
 */
class TutorInteractionServiceAiDisabledTest {

  private final ObjectMapper mapper = new ObjectMapper();
  private final CallerIdentity actor =
      new CallerIdentity("practice-service", UUID.randomUUID(), "req-1", "trace-1");

  private final ModelInvocationService models = mock(ModelInvocationService.class);
  private final VerificationIdempotencyPort idempotency = mock(VerificationIdempotencyPort.class);
  private final TutorInteractionAuditPort audit = mock(TutorInteractionAuditPort.class);
  private final ConversationRepository conversations = mock(ConversationRepository.class);
  private final MessageRepository messages = mock(MessageRepository.class);
  private final TutorQuotaPolicy quotaPolicy = mock(TutorQuotaPolicy.class);
  private final TutorIntentClassifier classifier = mock(TutorIntentClassifier.class);
  private final TutorMaterialLookup material = TutorMaterialLookup.disabled();
  private final TutorRulesFallback rulesFallback = TutorRulesFallback.disabled();
  private final CourseAiModePort modePort = mock(CourseAiModePort.class);

  private final TutorMaterials materials = mock(TutorMaterials.class);
  private TutorInteractionService service;

  @BeforeEach
  void setUp() {
    when(idempotency.replay(anyString(), any(), any(), anyString())).thenReturn(Optional.empty());
    when(conversations.save(any()))
        .thenAnswer(invocation -> invocation.getArgument(0, Conversation.class));
    when(messages.findByConversationId(any())).thenReturn(List.of());
    when(classifier.classify(any(), any())).thenReturn(TutorIntentClassifier.Classification.NONE);

    var guard = new CourseAiGuard(modePort);
    service =
        new TutorInteractionService(
            models,
            new TutorInteractionService.Bookkeeping(idempotency, audit, mapper),
            new TutorInteractionService.ConversationStore(conversations, messages),
            new TutorMetrics(),
            2000,
            new TutorInteractionService.Policies(
                new TutorInteractionService.Guards(quotaPolicy, classifier, material, rulesFallback), materials));
    service.setCourseAiGuard(guard);
    // La construcción consulta enabled() para describir etapas económicas; verificamos
    // que la solicitud NO_AI no consulte ni invoque al clasificador después de ese armado.
    clearInvocations(classifier);
  }

  @ParameterizedTest
  @EnumSource(
      value = CourseAiMode.class,
      names = {"NO_AI", "UNKNOWN"})
  @DisplayName("Curso sin IA responde 200 unavailable con ai_disabled en español y sin tocar modelo ni cuota")
  void courseWithoutAiReturnsUnavailableInSpanish(CourseAiMode mode) {
    UUID cohort = UUID.randomUUID();
    when(modePort.modeOf(cohort)).thenReturn(mode);

    var request = request(cohort, "hola tutor, no entiendo", "es");
    var selected = new TutorInteractionService.Request(request.identity(), request.content(), request.safety(),
        List.of(UUID.randomUUID()));
    UUID key = UUID.randomUUID();

    var response = service.respond(selected, key, actor);
    verifyNoInteractions(materials);

    assertThat(response.state()).isEqualTo("unavailable");
    assertThat(response.message())
        .isEqualTo("El tutor con IA no está habilitado para este curso.");
    assertThat(response.source()).isNotNull();
    assertThat(response.source().origin()).isEqualTo("unavailable");
    assertThat(response.source().incidentReason()).isEqualTo("ai_disabled");

    // Clasificador, modelo y cuota tienen 0 invocaciones
    verifyNoInteractions(models);
    verifyNoInteractions(classifier);
    verify(quotaPolicy, never()).enforce(any(), any(), any(), any(), any(), any());

    // El turno queda guardado
    verify(conversations).save(any());
    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<Message>> captor = ArgumentCaptor.forClass(List.class);
    verify(messages).saveAll(captor.capture());
    List<Message> saved = captor.getValue();
    assertThat(saved).hasSize(2);
    Message student = saved.get(0);
    Message tutor = saved.get(1);
    assertThat(student.rol()).isEqualTo(Message.ROL_ALUMNO);
    assertThat(student.contenido()).isEqualTo("hola tutor, no entiendo");
    assertThat(student.origen()).isEqualTo("unavailable");
    assertThat(student.motivoIncidente()).isEqualTo("ai_disabled");

    assertThat(tutor.rol()).isEqualTo(Message.ROL_TUTOR);
    assertThat(tutor.contenido())
        .isEqualTo("El tutor con IA no está habilitado para este curso.");
    assertThat(tutor.origen()).isEqualTo("unavailable");
    assertThat(tutor.motivoIncidente()).isEqualTo("ai_disabled");

    // Idempotencia y auditoría completadas
    verify(idempotency).complete(eq("tutor.interaction"), eq(actor), eq(key), any(), any());
    verify(audit).record(eq("tutor.interaction"), eq("tutor-interaction"), any(), eq(actor), anyString());
  }

  @ParameterizedTest
  @EnumSource(
      value = CourseAiMode.class,
      names = {"NO_AI", "UNKNOWN"})
  @DisplayName("Curso sin IA responde 200 unavailable con ai_disabled en inglés")
  void courseWithoutAiReturnsUnavailableInEnglish(CourseAiMode mode) {
    UUID cohort = UUID.randomUUID();
    when(modePort.modeOf(cohort)).thenReturn(mode);

    var request = request(cohort, "can you help me with this problem?", "en");
    UUID key = UUID.randomUUID();

    var response = service.respond(request, key, actor);

    assertThat(response.state()).isEqualTo("unavailable");
    assertThat(response.message())
        .isEqualTo("The AI tutor is not enabled for this course.");
    assertThat(response.source().origin()).isEqualTo("unavailable");
    assertThat(response.source().incidentReason()).isEqualTo("ai_disabled");

    verifyNoInteractions(models);
    verify(quotaPolicy, never()).enforce(any(), any(), any(), any(), any(), any());
  }

  @Test
  @DisplayName("Curso con IA habilitada sigue el flujo normal con invocación al modelo")
  void courseWithAiEnabledFollowsNormalFlow() {
    UUID cohort = UUID.randomUUID();
    when(modePort.modeOf(cohort)).thenReturn(CourseAiMode.AI_ENABLED);
    when(models.invokeWithActor(eq(ModelFunction.TUTOR), anyString(), anyString(), any(), any()))
        .thenReturn(new ModelInvocationResult("Pensá en los tipos de datos.", "gpt-4", "v1"));

    var request = request(cohort, "¿qué tipo de dato uso?", "es");
    UUID key = UUID.randomUUID();

    var response = service.respond(request, key, actor);

    assertThat(response.state()).isEqualTo("completed");
    assertThat(response.message()).isEqualTo("Pensá en los tipos de datos.");
    assertThat(response.source().origin()).isEqualTo("model");
    assertThat(response.source().incidentReason()).isNull();

    verify(quotaPolicy).enforce(any(), any(), any(), any(), any(), any());
    verify(models).invokeWithActor(eq(ModelFunction.TUTOR), anyString(), anyString(), any(), any());
  }

  @Test
  @DisplayName("Curso sin IA reutiliza conversación existente si se provee conversacionId")
  void courseWithoutAiReusesExistingConversation() {
    UUID cohort = UUID.randomUUID();
    UUID convId = UUID.randomUUID();
    UUID learnerId = UUID.randomUUID();
    UUID challengeId = UUID.randomUUID();

    when(modePort.modeOf(cohort)).thenReturn(CourseAiMode.NO_AI);
    Conversation existing = Conversation.nueva(cohort, learnerId, challengeId, "Desafío");
    when(conversations.findById(convId)).thenReturn(Optional.of(existing));

    var request =
        new TutorInteractionService.Request(
            new TutorInteractionService.Request.Identity(
                UUID.randomUUID(), challengeId, cohort, learnerId),
            new TutorInteractionService.Request.Content("ayuda", convId, "es"),
            new TutorInteractionService.Request.Safety("low", null));

    var response = service.respond(request, UUID.randomUUID(), actor);

    assertThat(response.state()).isEqualTo("unavailable");
    assertThat(response.conversacionId()).isEqualTo(existing.id());
    verify(conversations, never()).save(any());
  }

  private static TutorInteractionService.Request request(
      UUID courseCohortId, String message, String language) {
    return new TutorInteractionService.Request(
        new TutorInteractionService.Request.Identity(
            UUID.randomUUID(), UUID.randomUUID(), courseCohortId, UUID.randomUUID()),
        new TutorInteractionService.Request.Content(message, null, language),
        new TutorInteractionService.Request.Safety("low", null));
  }
}
