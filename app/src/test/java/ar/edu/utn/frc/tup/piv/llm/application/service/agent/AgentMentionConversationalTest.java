package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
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
import ar.edu.utn.frc.tup.piv.llm.moderation.application.port.ModerationDecisionUseCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionEnum;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Modo conversacional: el agente responde con el material y sus citas, con lo
 * que sabe sobre un tema del curso (con el aviso), charla o rechaza con
 * amabilidad lo ajeno al curso, y controla el largo antes de publicar. */
class AgentMentionConversationalTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final String STUDENT = "student-7";
  private static final CallerIdentity ACTOR =
      new CallerIdentity("chat-service", UUID.randomUUID(), "req-1", null);

  private final TutorRagContextPort ragContext = mock(TutorRagContextPort.class);
  private final ModelInvocationService models = mock(ModelInvocationService.class);
  private final ModerationDecisionUseCase moderation = mock(ModerationDecisionUseCase.class);
  private final RagQueryGuardrail guardrail = mock(RagQueryGuardrail.class);
  private final QuotaRegistry quota = new QuotaRegistry();
  private AgentMentionService service;

  @BeforeEach
  void setUp() {
    when(guardrail.validate(anyString(), anyString())).thenReturn(RagQueryGuardrail.ValidationResult.ok());
    when(moderation.decide(any())).thenReturn(ModerationDecision.allow("m", "CLEAN", "mock", 5, "h"));
    service = new AgentMentionService(
        new AgentMentionService.Retrieval(mock(RagQueryService.class), ragContext),
        models, moderation,
        new AgentMentionService.UsageTracking(quota, null),
        new AgentMentionService.Guardrails(new AgentSelfMentionSanitizer(), guardrail),
        1000L);
    service.setConversational(true);
  }

  private static AgentMentionService.Request mention(String text) {
    return new AgentMentionService.Request(UUID.randomUUID().toString(), COURSE.toString(), "canal",
        "student", STUDENT, text);
  }

  private static DocumentChunk chunk(int page, String text) {
    return DocumentChunk.nuevo(COURSE, UUID.randomUUID(), "apunte.pdf", page, page, text).conSimilitud(0.5);
  }

  private void withoutSupport(String text, List<DocumentChunk> nearby) {
    when(ragContext.contextFor(COURSE, text)).thenReturn(new TutorRagContextPort.RagContext(
        List.of(), List.of(), new SupportAssessment.InsufficientSupport(0, 2), !nearby.isEmpty(), nearby));
  }

  private void modelSays(String reply) {
    when(models.invokeWithActor(eq(ModelFunction.AGENT), anyString(), anyString(), any(), any()))
        .thenReturn(new ModelInvocationResult(reply, "tok", "model-v1"));
  }

  private int remaining() {
    return quota.getRemaining(QuotaRegistry.FUNCTION_AGENT, STUDENT);
  }

  @Test
  void aGreetingGetsAWarmReplyWithoutNoticeOrCitations() {
    withoutSupport("@agente hola", List.of(chunk(2, "Pilas y colas")));
    modelSays("[CHARLA] ¡Hola! ¿De qué tema querés hablar hoy? Podemos ver pilas y colas.");
    int before = remaining();

    var response = service.processMention(mention("@agente hola"), ACTOR).orElseThrow();

    assertThat(response.status()).isEqualTo(AgentMentionService.STATUS_OK);
    assertThat(response.replyText())
        .isEqualTo("¡Hola! ¿De qué tema querés hablar hoy? Podemos ver pilas y colas.");
    assertThat(response.citations()).isEmpty();
    assertThat(remaining()).isEqualTo(before - 1);
    ArgumentCaptor<String> system = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<String> user = ArgumentCaptor.forClass(String.class);
    verify(models).invokeWithActor(eq(ModelFunction.AGENT), system.capture(), user.capture(), any(), any());
    assertThat(system.getValue()).isEqualTo(AgentPromptBuilder.CONVERSATIONAL_SYSTEM_PROMPT);
    assertThat(user.getValue()).contains("<material_no_confiable>").contains("Pilas y colas")
        .contains("más parecidos a la pregunta");
  }

  @Test
  void aNearbyChunkTheModelUsesIsPublishedAsMaterialWithItsCitation() {
    withoutSupport("@agente ¿qué es un microservicio?",
        List.of(chunk(5, "Un microservicio es un servicio chico y desplegable por separado.")));
    modelSays("[MATERIAL] Es un servicio chico que se despliega solo, sin arrastrar al resto.");

    var response = service.processMention(mention("@agente ¿qué es un microservicio?"), ACTOR)
        .orElseThrow();

    assertThat(response.replyText()).startsWith("Es un servicio chico")
        .doesNotContain(AgentReply.OUTSIDE_MATERIAL_NOTICE);
    assertThat(response.citations()).singleElement()
        .satisfies(citation -> assertThat(citation.pageNumber()).isEqualTo(5));
  }

  @Test
  void withoutAnyMaterialAMaterialTagIsPublishedWithTheNotice() {
    withoutSupport("@agente ¿qué es un patrón?", List.of());
    modelSays("[MATERIAL] Un patrón es una solución probada a un problema que se repite.");

    var response = service.processMention(mention("@agente ¿qué es un patrón?"), ACTOR).orElseThrow();

    assertThat(response.replyText()).endsWith(AgentReply.OUTSIDE_MATERIAL_NOTICE);
    assertThat(response.citations()).isEmpty();
    ArgumentCaptor<String> user = ArgumentCaptor.forClass(String.class);
    verify(models).invokeWithActor(any(), anyString(), user.capture(), any(), any());
    assertThat(user.getValue()).contains("no se encontró material del curso")
        .doesNotContain("<material_no_confiable>");
  }

  @Test
  void theModelReadsTheWholeChunkUpToItsCapAndNotJustTheCitationExcerpt() {
    String text = "Introducción. " + "x".repeat(400) + " DENTRO-DEL-TOPE " + "y".repeat(1200)
        + " FUERA-DEL-TOPE";
    supported("@agente ¿qué dice el apunte?", chunk(7, text));
    modelSays("[MATERIAL] Dice varias cosas.");

    var response = service.processMention(mention("@agente ¿qué dice el apunte?"), ACTOR).orElseThrow();

    ArgumentCaptor<String> user = ArgumentCaptor.forClass(String.class);
    verify(models).invokeWithActor(any(), anyString(), user.capture(), any(), any());
    assertThat(user.getValue()).contains("DENTRO-DEL-TOPE").doesNotContain("FUERA-DEL-TOPE");
    assertThat(response.citations()).singleElement()
        .satisfies(citation -> assertThat(citation.excerpt())
            .hasSizeLessThanOrEqualTo(AgentMentionLimits.EXCERPT_MAX_CHARS));
  }

  @Test
  void somethingOutsideTheCourseIsDeclinedKindlyWithoutNotice() {
    withoutSupport("@agente receta de pizza", List.of());
    modelSays("[FUERA_DEL_CURSO] Con eso no te puedo ayudar, pero preguntame algo del curso.");

    var response = service.processMention(mention("@agente receta de pizza"), ACTOR).orElseThrow();

    assertThat(response.status()).isEqualTo(AgentMentionService.STATUS_OK);
    assertThat(response.replyText())
        .isEqualTo("Con eso no te puedo ayudar, pero preguntame algo del curso.")
        .doesNotContain(AgentReply.OUTSIDE_MATERIAL_NOTICE);
  }

  @Test
  void aCourseTopicOutsideTheMaterialCarriesTheNoticeAndNoCitations() {
    withoutSupport("@agente ¿qué es un árbol B?", List.of(chunk(4, "Árboles binarios")));
    modelSays("[TEMA_DEL_CURSO] Un árbol B guarda varias claves por nodo y se mantiene balanceado.");

    var response = service.processMention(mention("@agente ¿qué es un árbol B?"), ACTOR).orElseThrow();

    assertThat(response.status()).isEqualTo(AgentMentionService.STATUS_OK);
    assertThat(response.replyText())
        .startsWith("Un árbol B guarda")
        .endsWith(AgentReply.OUTSIDE_MATERIAL_NOTICE)
        .hasSizeLessThanOrEqualTo(AgentMentionLimits.ANSWER_MAX_CHARS);
    assertThat(response.citations()).isEmpty();
  }

  @Test
  void onlyTheClosestNearbyChunksReachThePrompt() {
    List<DocumentChunk> nearby =
        IntStream.rangeClosed(1, 5).mapToObj(i -> chunk(i, "fragmento-" + i)).toList();
    withoutSupport("@agente hola", nearby);
    modelSays("[CHARLA] Hola.");

    service.processMention(mention("@agente hola"), ACTOR);

    ArgumentCaptor<String> user = ArgumentCaptor.forClass(String.class);
    verify(models).invokeWithActor(any(), anyString(), user.capture(), any(), any());
    assertThat(user.getValue()).contains("fragmento-1", "fragmento-2", "fragmento-3")
        .doesNotContain("fragmento-4").doesNotContain("fragmento-5");
  }

  @Test
  void anEmptyModelReplyFallsBackToTheAbstention() {
    withoutSupport("@agente hola", List.of());
    modelSays("[CHARLA]   ");

    var response = service.processMention(mention("@agente hola"), ACTOR).orElseThrow();

    assertThat(response.status()).isEqualTo(AgentMentionService.STATUS_BLOCKED_NO_SOURCE);
    assertThat(response.replyText()).isEqualTo(AgentMentionService.ABSTENTION_MESSAGE);
  }

  @Test
  void theConversationalReplyGoesThroughModeration() {
    withoutSupport("@agente hola", List.of());
    modelSays("[CHARLA] Hola.");
    ModerationDecision blocked = mock(ModerationDecision.class);
    when(blocked.getDecision()).thenReturn(ModerationDecisionEnum.BLOCK);
    when(moderation.decide(any())).thenReturn(blocked);

    var response = service.processMention(mention("@agente hola"), ACTOR).orElseThrow();

    assertThat(response.status()).isEqualTo(AgentMentionService.STATUS_BLOCKED);
    assertThat(response.replyText()).isEqualTo(AgentMentionService.MODERATION_BLOCKED_MESSAGE);
  }

  @Test
  void turnedOffItAbstainsWithoutCallingTheModelNorSpendingQuota() {
    service.setConversational(false);
    withoutSupport("@agente hola", List.of(chunk(1, "Pilas")));
    int before = remaining();

    var response = service.processMention(mention("@agente hola"), ACTOR).orElseThrow();

    assertThat(response.status()).isEqualTo(AgentMentionService.STATUS_BLOCKED_NO_SOURCE);
    assertThat(response.replyText()).isEqualTo(AgentMentionService.ABSTENTION_MESSAGE);
    assertThat(remaining()).isEqualTo(before);
    verify(models, never()).invokeWithActor(any(), anyString(), anyString(), any(), any());
  }

  @Test
  void withSupportItAnswersFromTheMaterialInItsOwnWordsWithCitations() {
    supported("@agente ¿qué es una pila?", chunk(3, "Una pila es LIFO."));
    modelSays("[MATERIAL] ¡Buena pregunta! Una pila es LIFO: sale primero lo último que entró.");

    var response = service.processMention(mention("@agente ¿qué es una pila?"), ACTOR).orElseThrow();

    assertThat(response.status()).isEqualTo(AgentMentionService.STATUS_OK);
    assertThat(response.replyText()).startsWith("¡Buena pregunta!")
        .doesNotContain(AgentReply.OUTSIDE_MATERIAL_NOTICE);
    assertThat(response.citations()).singleElement()
        .satisfies(citation -> assertThat(citation.pageNumber()).isEqualTo(3));
    ArgumentCaptor<String> user = ArgumentCaptor.forClass(String.class);
    verify(models).invokeWithActor(any(), eq(AgentPromptBuilder.CONVERSATIONAL_SYSTEM_PROMPT),
        user.capture(), any(), any());
    assertThat(user.getValue()).contains("alcanza como fuente para responder");
  }

  @Test
  void withSupportACourseTopicTheMaterialDoesNotCoverGetsTheNoticeAndNoCitations() {
    supported("@agente ¿qué es Java?", chunk(9, "Bibliografía: Programación con Java y CORBA."));
    modelSays("[TEMA_DEL_CURSO] Java es un lenguaje orientado a objetos que corre sobre la JVM.");

    var response = service.processMention(mention("@agente ¿qué es Java?"), ACTOR).orElseThrow();

    assertThat(response.replyText()).startsWith("Java es un lenguaje")
        .endsWith(AgentReply.OUTSIDE_MATERIAL_NOTICE);
    assertThat(response.citations()).isEmpty();
  }

  @Test
  void aLongReplyIsCondensedByTheModelBeforeItIsPublished() {
    withoutSupport("@agente explicame recursión", List.of());
    String longReply = "La recursión resuelve un problema llamándose a sí misma. ".repeat(20);
    modelSays("[TEMA_DEL_CURSO] " + longReply);
    when(models.invokeWithActor(eq(ModelFunction.AGENT), startsWith("Condensá"), anyString(), any(), any()))
        .thenReturn(new ModelInvocationResult("Una función recursiva se llama a sí misma hasta un caso"
            + " base.", "tok", "model-v1"));

    var response = service.processMention(mention("@agente explicame recursión"), ACTOR).orElseThrow();

    assertThat(response.replyText())
        .isEqualTo("Una función recursiva se llama a sí misma hasta un caso base. "
            + AgentReply.OUTSIDE_MATERIAL_NOTICE)
        .hasSizeLessThanOrEqualTo(AgentMentionLimits.ANSWER_MAX_CHARS);
    ArgumentCaptor<String> user = ArgumentCaptor.forClass(String.class);
    verify(models).invokeWithActor(any(), startsWith("Condensá"), user.capture(), any(), any());
    assertThat(user.getValue()).contains("<respuesta_larga>").contains("La recursión resuelve");
  }

  @Test
  void whenTheCondensedReplyIsEmptyOrStillLongItIsCutAtASentence() {
    withoutSupport("@agente hola", List.of());
    String longGreeting = "¡Hola! Qué bueno verte por acá. ".repeat(40);
    modelSays("[CHARLA] " + longGreeting);
    when(models.invokeWithActor(eq(ModelFunction.AGENT), startsWith("Condensá"), anyString(), any(), any()))
        .thenReturn(new ModelInvocationResult("  ", "tok", "model-v1"));

    var response = service.processMention(mention("@agente hola"), ACTOR).orElseThrow();

    assertThat(response.replyText()).startsWith("¡Hola!").matches("(?s).*[.!?]")
        .hasSizeLessThanOrEqualTo(AgentMentionLimits.ANSWER_MAX_CHARS);
  }

  @Test
  void whenCondensingFailsTheOriginalReplyIsCutAtTheLastSentence() {
    withoutSupport("@agente hola", List.of());
    String sentence = "Hola, me alegra verte. ";
    String longGreeting = sentence.repeat(100);
    modelSays("[CHARLA] " + longGreeting);
    when(models.invokeWithActor(eq(ModelFunction.AGENT), startsWith("Condensá"), anyString(), any(), any()))
        .thenThrow(new IllegalStateException("sensitive query"));

    var response = service.processMention(mention("@agente hola"), ACTOR).orElseThrow();

    int lastEnd = longGreeting.lastIndexOf('.', AgentMentionLimits.ANSWER_MAX_CHARS - 1);
    assertThat(response.status()).isEqualTo(AgentMentionService.STATUS_OK);
    assertThat(response.replyText()).isEqualTo(longGreeting.substring(0, lastEnd + 1));
  }

  @Test
  void aShortReplyIsNotSentToBeCondensed() {
    withoutSupport("@agente hola", List.of());
    modelSays("[CHARLA] ¡Hola! ¿De qué tema querés hablar hoy?");

    service.processMention(mention("@agente hola"), ACTOR);

    verify(models, never()).invokeWithActor(any(), startsWith("Condensá"), anyString(), any(), any());
  }

  private void supported(String text, DocumentChunk evidence) {
    when(ragContext.contextFor(COURSE, text)).thenReturn(
        new TutorRagContextPort.RagContext(List.of(evidence), List.of(),
            new SupportAssessment.Supported(List.of(evidence))));
  }
}
