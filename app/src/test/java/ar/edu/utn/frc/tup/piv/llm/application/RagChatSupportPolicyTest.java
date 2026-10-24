package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.IdempotencyRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagChatService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagQueryGuardrail;
import ar.edu.utn.frc.tup.piv.llm.application.service.TutorInteractionService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.ConversationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.MessageRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.mockito.ArgumentCaptor;

/** LLM-EP09-H04: la política de respaldo se evalúa después de la búsqueda y antes del modelo; sin
 * respaldo suficiente el chat se abstiene con 0 tokens (#3956). Una cita del modelo que no está
 * entre los fragmentos recuperados convierte la respuesta en abstención (#3958). */
@ExtendWith(OutputCaptureExtension.class)
class RagChatSupportPolicyTest {
  private final ModelInvocationService models = mock(ModelInvocationService.class);
  private final EmbeddingInvocationService embeddings = mock(EmbeddingInvocationService.class);
  private final VectorStorePort vectorStore = mock(VectorStorePort.class);
  private final RagDocumentRepository documents = mock(RagDocumentRepository.class);
  private final ConversationRepository conversations = mock(ConversationRepository.class);
  private final MessageRepository messages = mock(MessageRepository.class);
  private final AuditRepository audit = mock(AuditRepository.class);
  private final IdempotencyRepository idempotency = mock(IdempotencyRepository.class);
  private final AtomicReference<SupportPolicy> policy =
      new AtomicReference<>(new SupportPolicy(0.75, 5, 2));
  private final java.util.concurrent.atomic.AtomicBoolean excludeSuspect =
      new java.util.concurrent.atomic.AtomicBoolean(false);
  private static final String TRACEPARENT =
      "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
  private final UUID cohort = UUID.randomUUID();
  private final UUID documentId = UUID.randomUUID();
  private RagChatService service;

  @BeforeEach
  void setUp() {
    when(idempotency.replay(any(), any(), any(), any())).thenReturn(Optional.empty());
    when(conversations.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    when(messages.findByConversationId(any())).thenReturn(List.of());
    when(embeddings.embed(anyString(), any()))
        .thenReturn(new EmbeddingResult(new float[4], "fake", "m"));
    when(models.invokeWithActor(eq(ModelFunction.TUTOR), anyString(), anyString(), any(), any(), any()))
        .thenReturn(new ModelInvocationResult("respuesta del tutor", "fake", "fake-tutor"));
    when(documents.findActiveByCourse(cohort))
        .thenReturn(
            List.of(
                new RagDocument(
                    new RagDocument.Identity(documentId, cohort, OffsetDateTime.now()),
                    new RagDocument.Metadata("apunte.pdf", 10, 1, 1, "p"),
                    new RagDocument.Lifecycle(true))));
    service =
        new RagChatService(
            models,
            new RagChatService.RagRetrieval(
                embeddings,
                vectorStore,
                documents,
                new ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicyPort() {
                  @Override
                  public SupportPolicy current() {
                    return policy.get();
                  }

                  @Override
                  public boolean excludeSuspectChunks() {
                    return excludeSuspect.get();
                  }
                }),
            new TutorInteractionService.ConversationStore(conversations, messages),
            new RagQueryGuardrail(),
            new RagChatService.Bookkeeping(audit, idempotency, new ObjectMapper()),
            new RagChatService.Timeouts(1000, 1000));
  }

  private DocumentChunk chunk(String content, double score) {
    return DocumentChunk.nuevo(cohort, documentId, "apunte.pdf", 3, 0, content).conSimilitud(score);
  }

  private RagChatService.Response ask(String pregunta) {
    return service.responder(
        new RagChatService.Request(cohort, UUID.randomUUID(), List.of(documentId), pregunta, null),
        UUID.randomUUID(),
        new CallerIdentity("practice-service", UUID.randomUUID(), "req-1", TRACEPARENT));
  }

  @Test
  void insufficientSupportAbstainsWithZeroTokensAndNeverCallsTheModel() {
    when(vectorStore.searchTopK(any(), any(), any(), anyInt()))
        .thenReturn(List.of(chunk("relevante", 0.90), chunk("poco relevante", 0.40)));

    var response = ask("¿cómo se balancea un árbol AVL?");

    assertThat(response.estado()).isEqualTo(RagChatService.ESTADO_SIN_RESPALDO);
    assertThat(response.tokensGastados()).isZero();
    assertThat(response.fuentes()).isEmpty();
    assertThat(response.respuesta()).contains("no alcanza");
    assertThat(response.mensajeValidacion()).isEqualTo(
        "Fragmentos con respaldo suficiente: 1 de 2 requeridos.");
    verify(models, never()).invokeWithActor(any(), anyString(), anyString(), any(), any(), any());
    verify(conversations, never()).save(any());
    verify(messages, never()).save(any());
  }

  @Test
  void anEmptySearchAlsoAbstains() {
    when(vectorStore.searchTopK(any(), any(), any(), anyInt())).thenReturn(List.of());

    assertThat(ask("¿qué es un heap?").estado()).isEqualTo(RagChatService.ESTADO_SIN_RESPALDO);
    verify(models, never()).invokeWithActor(any(), anyString(), anyString(), any(), any(), any());
  }

  @Test
  void theSearchUsesTheTopKOfThePolicy() {
    when(vectorStore.searchTopK(any(), any(), any(), anyInt())).thenReturn(List.of());

    ask("¿qué es un heap?");

    verify(vectorStore).searchTopK(eq(cohort), eq(List.of(documentId)), any(), eq(5));
  }

  @Test
  void withSupportOnlyTheEvidenceAboveTheThresholdReachesThePromptAndTheCitations() {
    when(vectorStore.searchTopK(any(), any(), any(), anyInt()))
        .thenReturn(
            List.of(chunk("evidencia uno", 0.90), chunk("evidencia dos", 0.80),
                chunk("ruido debajo del umbral", 0.10)));

    var response = ask("¿cómo se balancea un árbol AVL?");

    assertThat(response.estado()).isEqualTo("OK");
    assertThat(response.fuentes())
        .extracting(RagChatService.SourceCitation::textoExtracto)
        .containsExactly("evidencia uno", "evidencia dos");
    ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
    verify(models).invokeWithActor(eq(ModelFunction.TUTOR), anyString(), prompt.capture(), any(), any(), any());
    assertThat(prompt.getValue()).contains("evidencia uno", "evidencia dos")
        .doesNotContain("ruido debajo del umbral");
  }

  @Test
  void anAdminChangeToThePolicyAppliesOnTheNextQuestion() {
    when(vectorStore.searchTopK(any(), any(), any(), anyInt()))
        .thenReturn(List.of(chunk("relevante", 0.90)));

    assertThat(ask("primera pregunta sobre AVL").estado())
        .isEqualTo(RagChatService.ESTADO_SIN_RESPALDO);
    policy.set(new SupportPolicy(0.75, 5, 1));
    assertThat(ask("segunda pregunta sobre árboles AVL").estado()).isEqualTo("OK");
    verify(models, times(1)).invokeWithActor(any(), anyString(), anyString(), any(), any(), any());
  }

  /** #3958: la lista de fuentes sale de la búsqueda; lo que el modelo escriba no la altera. */
  @Test
  void theSourcesListAlwaysComesFromTheSearchNotFromTheModel() {
    policy.set(new SupportPolicy(0.75, 5, 1));
    when(vectorStore.searchTopK(any(), any(), any(), anyInt()))
        .thenReturn(List.of(chunk("evidencia", 0.90)));
    when(models.invokeWithActor(eq(ModelFunction.TUTOR), anyString(), anyString(), any(), any(), any()))
        .thenReturn(
            new ModelInvocationResult(
                "Según [Fuente: \"apunte.pdf\" | Página 3], el árbol se rota.", "fake", "m"));

    var response = ask("¿cómo se rota un AVL?");

    assertThat(response.estado()).isEqualTo("OK");
    assertThat(response.fuentes()).singleElement().satisfies(source -> {
      assertThat(source.documentName()).isEqualTo("apunte.pdf");
      assertThat(source.pageNumber()).isEqualTo(3);
    });
  }

  @Test
  void anInventedCitationTurnsTheAnswerIntoAnAbstentionAndIsLoggedWithTrace(
      CapturedOutput output) {
    policy.set(new SupportPolicy(0.75, 5, 1));
    when(vectorStore.searchTopK(any(), any(), any(), anyInt()))
        .thenReturn(List.of(chunk("evidencia", 0.90)));
    String modelText = "Como explica [Fuente: \"apunte.pdf\" | Página 99], la rotación es doble.";
    when(models.invokeWithActor(eq(ModelFunction.TUTOR), anyString(), anyString(), any(), any(), any()))
        .thenReturn(new ModelInvocationResult(modelText, "fake", "m"));

    var response = ask("¿cuándo se hace una rotación doble?");

    assertThat(response.estado()).isEqualTo(RagChatService.ESTADO_CITA_INVALIDA);
    assertThat(response.respuesta()).doesNotContain("Página 99").contains("respaldada");
    assertThat(response.fuentes()).isEmpty();
    assertThat(response.mensajeValidacion()).contains("no estaban entre los fragmentos");
    assertThat(output.getOut())
        .contains("cita inválida", TRACEPARENT, "requestId=req-1", "pageNumber=99")
        .doesNotContain("la rotación es doble");
  }

  /** #3960: con el parámetro activo, la búsqueda deja afuera los fragmentos marcados. */
  @Test
  void withTheExclusionOnTheSearchSkipsSuspectChunks() {
    excludeSuspect.set(true);
    when(vectorStore.searchTopKExcludingSuspects(any(), any(), any(), anyInt())).thenReturn(List.of());

    assertThat(ask("¿qué es un heap?").estado()).isEqualTo(RagChatService.ESTADO_SIN_RESPALDO);

    verify(vectorStore).searchTopKExcludingSuspects(eq(cohort), eq(List.of(documentId)), any(), eq(5));
    verify(vectorStore, never()).searchTopK(any(), any(), any(), anyInt());
  }
}
