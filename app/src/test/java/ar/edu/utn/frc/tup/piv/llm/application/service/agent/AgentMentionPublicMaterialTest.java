package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TutorRagContextPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagQueryGuardrail;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportAssessment;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.agent.AgentSelfMentionSanitizer;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ModerationDecisionCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.port.ModerationDecisionUseCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** En lugares públicos el agente busca solo en material abierto para todo el
 * curso, manda el contexto como no confiable y devuelve citas completas. */
class AgentMentionPublicMaterialTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID DOCUMENT = UUID.randomUUID();
  private static final CallerIdentity ACTOR = new CallerIdentity("tema-14-community-service", UUID.randomUUID(),
      "req-1", null);

  private final TutorRagContextPort ragContext = mock(TutorRagContextPort.class);
  private final PublicMaterialService publicMaterial = mock(PublicMaterialService.class);
  private final ModelInvocationService models = mock(ModelInvocationService.class);
  private final ModerationDecisionUseCase moderation = mock(ModerationDecisionUseCase.class);
  private final RagQueryGuardrail guardrail = mock(RagQueryGuardrail.class);
  private AgentMentionService service;

  @BeforeEach
  void setUp() {
    when(guardrail.validate(anyString(), anyString())).thenReturn(RagQueryGuardrail.ValidationResult.ok());
    when(moderation.decide(any())).thenReturn(ModerationDecision.allow("m", "CLEAN", "mock", 5, "h"));
    when(models.invokeWithActor(eq(ModelFunction.AGENT), anyString(), anyString(), any(), any()))
        .thenReturn(new ModelInvocationResult("Un TAD define operaciones.", "tok", "model-v1"));
    when(publicMaterial.documentsFor(COURSE)).thenReturn(Set.of(DOCUMENT));
    service = new AgentMentionService(
        new AgentMentionService.Retrieval(mock(RagQueryService.class), ragContext, publicMaterial),
        models, moderation,
        new AgentMentionService.UsageTracking(new QuotaRegistry(), null),
        new AgentMentionService.Guardrails(new AgentSelfMentionSanitizer(), guardrail),
        1000L);
  }

  private static AgentMentionService.Request forumMention() {
    return new AgentMentionService.Request(UUID.randomUUID().toString(), COURSE.toString(), "post-1", "student",
        UUID.randomUUID().toString(), "@agente ¿qué es un TAD?",
        new MentionContext(MentionSource.COMMUNITY_EVENT, "FORUM_ANSWER", "post-1", "answer-1",
            new MentionContext.Background("TP2", "¿Cómo se define una pila?", List.of())));
  }

  @Test
  void searchesOnlyThePublicDocumentsAndSendsTheThreadAsUntrusted() {
    DocumentChunk chunk = DocumentChunk.nuevo(UUID.randomUUID(), DOCUMENT, "apunte.pdf", 5, 7,
        "Un TAD define datos y operaciones.").conSimilitud(0.9);
    when(ragContext.contextFor(COURSE, "@agente ¿qué es un TAD?", Set.of(DOCUMENT)))
        .thenReturn(new TutorRagContextPort.RagContext(List.of(chunk), List.of(),
            new SupportAssessment.Supported(List.of(chunk))));

    var response = service.processMention(forumMention(), ACTOR).orElseThrow();

    assertThat(response.status()).isEqualTo(AgentMentionService.STATUS_OK);
    assertThat(response.citations()).singleElement().satisfies(citation -> {
      assertThat(citation.documentId()).isEqualTo(DOCUMENT);
      assertThat(citation.chunkIndex()).isEqualTo(7);
      assertThat(citation.pageNumber()).isEqualTo(5);
    });
    ArgumentCaptor<String> system = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<String> user = ArgumentCaptor.forClass(String.class);
    verify(models).invokeWithActor(eq(ModelFunction.AGENT), system.capture(), user.capture(), any(), any());
    assertThat(system.getValue()).isEqualTo(AgentPromptBuilder.SYSTEM_PROMPT);
    assertThat(user.getValue()).contains("<contexto_no_confiable>").contains("Título del hilo: TP2")
        .contains("<material_no_confiable>");
    verify(ragContext, never()).contextFor(any(), anyString());
  }

  @Test
  void aLongAnswerIsShortenedBeforeModerationSoThatIsWhatGetsPublished() {
    DocumentChunk chunk = DocumentChunk.nuevo(UUID.randomUUID(), DOCUMENT, "apunte.pdf", 5, 7,
        "Un TAD define datos y operaciones.").conSimilitud(0.9);
    when(ragContext.contextFor(COURSE, "@agente ¿qué es un TAD?", Set.of(DOCUMENT)))
        .thenReturn(new TutorRagContextPort.RagContext(List.of(chunk), List.of(),
            new SupportAssessment.Supported(List.of(chunk))));
    String longAnswer = "Un TAD define los datos y las operaciones de una estructura. ".repeat(20);
    when(models.invokeWithActor(eq(ModelFunction.AGENT), anyString(), anyString(), any(), any()))
        .thenReturn(new ModelInvocationResult(longAnswer, "tok", "model-v1"));

    var response = service.processMention(forumMention(), ACTOR).orElseThrow();

    ArgumentCaptor<ModerationDecisionCommand> moderated = ArgumentCaptor.forClass(ModerationDecisionCommand.class);
    verify(moderation).decide(moderated.capture());
    assertThat(response.replyText()).hasSizeLessThanOrEqualTo(AgentMentionLimits.ANSWER_MAX_CHARS).endsWith(".");
    assertThat(moderated.getValue().text()).isEqualTo(response.replyText());
  }
}
