package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagQueryGuardrail;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.QuotaRegistry;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.RagQueryService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.agent.AgentSelfMentionSanitizer;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ModerationDecisionCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.port.ModerationDecisionUseCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Tests unitarios de AgentMentionService (HU LLM-S18-H01 · T2 + T3). Cubre: recuperación RAG
 * aislada por cohorte, abstención BLOCKED_NO_SOURCE, citas de documento/página y moderación de
 * salida.
 */
class AgentMentionServiceTest {

  private RagQueryService ragQueryService;
  private ModelInvocationService modelInvocationService;
  private ModerationDecisionUseCase moderationDecisionUseCase;
  private QuotaRegistry quotaRegistry;
  private AgentSelfMentionSanitizer sanitizer;
  private RagQueryGuardrail ragQueryGuardrail;
  private AgentMentionService service;

  private static final CallerIdentity ACTOR =
      new CallerIdentity("chat-service", UUID.randomUUID(), "req-1", "trace-1");

  private static final String COHORT_ID = UUID.randomUUID().toString();
  private static final String STUDENT_ID = "s-001";
  private static final String THREAD_ID = "thread-abc";

  @BeforeEach
  void setUp() {
    ragQueryService = mock(RagQueryService.class);
    modelInvocationService = mock(ModelInvocationService.class);
    moderationDecisionUseCase = mock(ModerationDecisionUseCase.class);
    quotaRegistry = mock(QuotaRegistry.class);
    sanitizer = new AgentSelfMentionSanitizer();
    ragQueryGuardrail = mock(RagQueryGuardrail.class);

    // Por defecto el guardrail aprueba todo
    when(ragQueryGuardrail.validate(anyString(), anyString()))
        .thenReturn(RagQueryGuardrail.ValidationResult.ok());

    // Por defecto la moderación aprueba
    when(moderationDecisionUseCase.decide(any(ModerationDecisionCommand.class)))
        .thenReturn(
            ModerationDecision.allow("msg-default", "CLEAN", "mock-classifier", 10, "hash"));

    service =
        new AgentMentionService(
            ragQueryService,
            modelInvocationService,
            moderationDecisionUseCase,
            quotaRegistry,
            sanitizer,
            ragQueryGuardrail);
  }

  // ─────────────────────────────────────────────────────────────
  // CA1 + Escenario 1: mención con fuentes → respuesta con citas
  // ─────────────────────────────────────────────────────────────

  @Nested
  @DisplayName("CA1 — Mención con respaldo en el material")
  class MentionWithSources {

    @Test
    @DisplayName("Debe retornar respuesta con al menos una cita de documento y página")
    void mentionWithSourcesReturnsAnswerWithCitations() {
      // Dado: hay chunks disponibles para la cohorte
      DocumentChunk chunk =
          DocumentChunk.nuevo(UUID.randomUUID(), UUID.randomUUID(), "Apunte de Sistemas",
                  47,
                  1,
                  "Un puntero almacena dirección de memoria.")
              .conSimilitud(0.85);
      when(ragQueryService.queryCohortContext(any(UUID.class), anyString(), anyInt()))
          .thenReturn(List.of(chunk));
      when(modelInvocationService.invokeWithActor(eq(ModelFunction.TUTOR), anyString(), anyString(), any(), nullable(CallerIdentity.class)))
          .thenReturn(
              new ModelInvocationResult(
                  "Un puntero es una variable que guarda la dirección.", "tok", "model-v1"));
      when(moderationDecisionUseCase.decide(any()))
          .thenReturn(ModerationDecision.allow("msg-1", "CLEAN", "mock", 5, "h1"));

      // Cuando: se procesa la mención
      Optional<AgentMentionService.Response> result =
          service.processMention(request("¿qué es un puntero?"), ACTOR);

      // Entonces: hay respuesta con citas
      assertThat(result).isPresent();
      AgentMentionService.Response resp = result.get();
      assertThat(resp.status()).isEqualTo(AgentMentionService.STATUS_OK);
      assertThat(resp.citations()).hasSize(1);
      assertThat(resp.citations().get(0).documentName()).isEqualTo("Apunte de Sistemas");
      assertThat(resp.citations().get(0).pageNumber()).isEqualTo(47);
      assertThat(resp.replyText()).isNotBlank();
      verify(modelInvocationService).invokeWithActor(eq(ModelFunction.TUTOR), anyString(), anyString(), any(), nullable(CallerIdentity.class));
    }

    @Test
    @DisplayName("T2 — la llamada al modelo se atribuye al dominio agent y a la cohorte de la mención")
    void theModelCallIsAttributedToTheAgentDomainAndTheCohort() {
      DocumentChunk chunk =
          DocumentChunk.nuevo(UUID.randomUUID(), UUID.randomUUID(), "Apunte", 3, 1, "Un puntero.")
              .conSimilitud(0.85);
      when(ragQueryService.queryCohortContext(any(UUID.class), anyString(), anyInt()))
          .thenReturn(List.of(chunk));
      var seen = new java.util.ArrayList<AiCallAttribution>();
      when(modelInvocationService.invokeWithActor(
              eq(ModelFunction.TUTOR), anyString(), anyString(), any(), nullable(CallerIdentity.class)))
          .thenAnswer(
              invocation -> {
                seen.add(AiCallScope.current());
                return new ModelInvocationResult("Respuesta.", "tok", "model-v1");
              });

      service.processMention(request("¿qué es un puntero?"), ACTOR);

      assertThat(seen).hasSize(1);
      assertThat(seen.getFirst().domain()).isEqualTo(AiCallDomain.AGENT);
      assertThat(seen.getFirst().courseCohortId()).isEqualTo(UUID.fromString(COHORT_ID));
      // El id de alumno de la prueba ("s-001") no es un UUID: no se inventa uno.
      assertThat(seen.getFirst().userId()).isNull();
      assertThat(AiCallScope.current()).isEqualTo(AiCallAttribution.NONE);
    }

    @Test
    @DisplayName("Las citas deben incluir nombre de documento y número de página exacto del chunk")
    void citationsIncludeDocumentNameAndPage() {
      DocumentChunk chunk1 =
          DocumentChunk.nuevo(UUID.randomUUID(), UUID.randomUUID(), "Manual C", 12, 0, "Texto sobre punteros")
              .conSimilitud(0.9);
      DocumentChunk chunk2 =
          DocumentChunk.nuevo(UUID.randomUUID(), UUID.randomUUID(), "Guía Práctica", 5, 0, "Ejemplo de uso")
              .conSimilitud(0.75);
      when(ragQueryService.queryCohortContext(any(UUID.class), anyString(), anyInt()))
          .thenReturn(List.of(chunk1, chunk2));
      when(modelInvocationService.invokeWithActor(eq(ModelFunction.TUTOR), anyString(), anyString(), any(), nullable(CallerIdentity.class)))
          .thenReturn(new ModelInvocationResult("Respuesta combinada", "tok", "model-v1"));
      when(moderationDecisionUseCase.decide(any()))
          .thenReturn(ModerationDecision.allow("msg-2", "CLEAN", "mock", 5, "h2"));

      Optional<AgentMentionService.Response> result =
          service.processMention(request("¿cómo uso punteros?"), ACTOR);

      assertThat(result).isPresent();
      assertThat(result.get().citations()).hasSize(2);
      assertThat(result.get().citations())
          .extracting(AgentMentionService.Citation::documentName)
          .containsExactly("Manual C", "Guía Práctica");
      assertThat(result.get().citations())
          .extracting(AgentMentionService.Citation::pageNumber)
          .containsExactly(12, 5);
    }

    @Test
    @DisplayName(
        "El RAG filtra estrictamente por cohortId: nunca mezcla documentos de otra cohorte")
    void ragFiltersAreStrictlyByCohort() {
      UUID specificCohort = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
      String cohortStr = specificCohort.toString();
      DocumentChunk chunk =
          DocumentChunk.nuevo(UUID.randomUUID(), UUID.randomUUID(), "Doc cohorte A", 1, 0, "contenido")
              .conSimilitud(0.8);
      when(ragQueryService.queryCohortContext(eq(specificCohort), anyString(), anyInt()))
          .thenReturn(List.of(chunk));
      when(modelInvocationService.invokeWithActor(any(), anyString(), anyString(), any(), nullable(CallerIdentity.class)))
          .thenReturn(new ModelInvocationResult("Respuesta", "tok", "model-v1"));
      when(moderationDecisionUseCase.decide(any()))
          .thenReturn(ModerationDecision.allow("msg-3", "CLEAN", "mock", 5, "h3"));

      AgentMentionService.Request req =
          new AgentMentionService.Request(
              UUID.randomUUID().toString(),
              cohortStr,
              THREAD_ID,
              "student",
              STUDENT_ID,
              "pregunta");
      Optional<AgentMentionService.Response> result = service.processMention(req, ACTOR);

      assertThat(result).isPresent();
      // El RAG fue invocado exactamente con el cohortId correcto (UUID derivado de la cadena)
      verify(ragQueryService).queryCohortContext(eq(specificCohort), anyString(), anyInt());
    }
  }

  // ─────────────────────────────────────────────────────────────
  // CA2 + Escenario 2: abstención BLOCKED_NO_SOURCE (T3)
  // ─────────────────────────────────────────────────────────────

  @Nested
  @DisplayName("CA2 — Abstención explícita cuando no hay respaldo suficiente")
  class AbstentionWhenNoSources {

    @Test
    @DisplayName("Sin fuentes en el material retorna BLOCKED_NO_SOURCE sin llamar al modelo")
    void mentionWithoutSourcesReturnsAbstentionWithoutCallingModel() {
      when(ragQueryService.queryCohortContext(any(UUID.class), anyString(), anyInt()))
          .thenReturn(List.of());

      Optional<AgentMentionService.Response> result =
          service.processMention(request("¿cuál es la capital de Francia?"), ACTOR);

      assertThat(result).isPresent();
      assertThat(result.get().status()).isEqualTo(AgentMentionService.STATUS_BLOCKED_NO_SOURCE);
      assertThat(result.get().replyText()).isEqualTo(AgentMentionService.ABSTENTION_MESSAGE);
      assertThat(result.get().citations()).isEmpty();
      // El modelo nunca fue invocado (0 tokens consumidos)
      verify(modelInvocationService, never()).invokeWithActor(any(), anyString(), anyString(), any(), nullable(CallerIdentity.class));
    }

    @Test
    @DisplayName("La respuesta de abstención no es silencio: incluye mensaje explicativo")
    void abstentionResponseIsExplicitNotSilence() {
      when(ragQueryService.queryCohortContext(any(UUID.class), anyString(), anyInt()))
          .thenReturn(List.of());

      Optional<AgentMentionService.Response> result =
          service.processMention(request("tema no cubierto"), ACTOR);

      assertThat(result).isPresent();
      assertThat(result.get().replyText()).isNotBlank();
      assertThat(result.get().replyText()).containsIgnoringCase("material");
    }
  }

  // ─────────────────────────────────────────────────────────────
  // Función propia del agente
  // ─────────────────────────────────────────────────────────────

  @Nested
  @DisplayName("AGENT — función propia con herencia de Tutor")
  class AgentModelOverride {

    @Test
    @DisplayName("Con override usa la función AGENT y no la del Tutor")
    void withAnOverrideItInvokesTheAgentFunction() {
      service.setAgentModelSelection(course -> ModelFunction.AGENT);
      DocumentChunk chunk =
          DocumentChunk.nuevo(UUID.randomUUID(), UUID.randomUUID(), "Apunte", 1, 1, "Un puntero.")
              .conSimilitud(0.85);
      when(ragQueryService.queryCohortContext(any(UUID.class), anyString(), anyInt()))
          .thenReturn(List.of(chunk));
      when(modelInvocationService.invokeWithActor(
              eq(ModelFunction.AGENT), anyString(), anyString(), any(), nullable(CallerIdentity.class)))
          .thenReturn(new ModelInvocationResult("Respuesta con AGENT.", "tok", "model-v1"));

      Optional<AgentMentionService.Response> result =
          service.processMention(request("¿qué es un puntero?"), ACTOR);

      assertThat(result).isPresent();
      verify(modelInvocationService).invokeWithActor(
          eq(ModelFunction.AGENT), anyString(), anyString(), any(), nullable(CallerIdentity.class));
      verify(modelInvocationService, never()).invokeWithActor(
          eq(ModelFunction.TUTOR), anyString(), anyString(), any(), nullable(CallerIdentity.class));
    }
  }

  // ─────────────────────────────────────────────────────────────
  // Helper
  // ─────────────────────────────────────────────────────────────

  private AgentMentionService.Request request(String text) {
    return new AgentMentionService.Request(
        UUID.randomUUID().toString(), COHORT_ID, THREAD_ID, "student", STUDENT_ID, text);
  }

  @Test
  @DisplayName("SDD 09 — reproduce el caso 27/10: 8 citas bajan a una por página y sin tablas crudas")
  void theRealCaseOfEightCitationsIsGroupedByPageAndCleaned() {
    UUID doc = UUID.randomUUID();
    String table = "| 0 | 0 | 0 |\n| --- | --- | --- |\n| 0 | 0 | 0 |";
    List<DocumentChunk> chunks =
        List.of(
            DocumentChunk.nuevo(UUID.randomUUID(), doc, "Manual", 4, 0, table)
                .conSimilitud(0.93).conClasificacion("TABLE", null),
            DocumentChunk.nuevo(UUID.randomUUID(), doc, "Manual", 4, 1,
                    "La evaluación formativa permite ajustar la enseñanza durante el proceso y no solo al final.")
                .conSimilitud(0.94),
            DocumentChunk.nuevo(UUID.randomUUID(), doc, "Manual", 4, 2, table)
                .conSimilitud(0.90).conClasificacion("TABLE", null),
            DocumentChunk.nuevo(UUID.randomUUID(), doc, "Manual", 5, 3, table)
                .conSimilitud(0.89).conClasificacion("TABLE", null),
            DocumentChunk.nuevo(UUID.randomUUID(), doc, "Manual", 8, 4, table)
                .conSimilitud(0.88).conClasificacion("TABLE", null),
            DocumentChunk.nuevo(UUID.randomUUID(), doc, "Manual", 8, 5,
                    "El diagrama muestra el recorrido de una inscripción entre sus componentes principales.")
                .conSimilitud(0.89).conClasificacion("DIAGRAM", null),
            DocumentChunk.nuevo(UUID.randomUUID(), doc, "Manual", 9, 6, table)
                .conSimilitud(0.86).conClasificacion("TABLE", null),
            DocumentChunk.nuevo(UUID.randomUUID(), doc, "Manual", 12, 7,
                    "La conclusión del capítulo resume los conceptos centrales del material estudiado.")
                .conSimilitud(0.85));
    when(ragQueryService.queryCohortContext(any(UUID.class), anyString(), anyInt()))
        .thenReturn(chunks);
    when(modelInvocationService.invokeWithActor(eq(ModelFunction.TUTOR), anyString(), anyString(),
            any(), nullable(CallerIdentity.class)))
        .thenReturn(new ModelInvocationResult("Respuesta con fuentes.", "tok", "model-v1"));

    var result = service.processMention(request("¿qué es la evaluación formativa?"), ACTOR);

    assertThat(result).isPresent();
    var citations = result.get().citations();
    assertThat(citations).hasSize(5);
    assertThat(citations).extracting(AgentMentionService.Citation::pageNumber)
        .containsExactly(4, 5, 8, 9, 12);
    assertThat(citations).allSatisfy(citation -> {
      assertThat(citation.excerpt()).doesNotStartWith("[Fuente:");
      assertThat(citation.excerpt()).doesNotStartWith("|");
      assertThat(citation.excerpt()).doesNotContain("|");
      assertThat(citation.excerpt().length()).isLessThanOrEqualTo(300);
    });
    assertThat(citations.get(0).excerpt()).contains("evaluación formativa");
    assertThat(citations.get(2).excerpt()).contains("diagrama");
  }
}
