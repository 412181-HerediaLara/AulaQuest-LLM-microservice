package ar.edu.utn.frc.tup.piv.llm.adapter.out.openanswer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagActiveDocumentQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerMaterialProperties;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.LexicalSearchPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Búsqueda del material por enunciado (STATEMENT_SEARCH, registro 2026-10-23). */
class RagStatementMaterialSearchTest {

  private static final UUID COHORT = UUID.randomUUID();
  private static final UUID DOCUMENT = UUID.randomUUID();
  private static final String STATEMENT = "Explicá qué política sigue una pila.";
  private static final float[] VECTOR = {0.1f, 0.2f};
  private static final OpenAnswerMaterialProperties PROPERTIES =
      new OpenAnswerMaterialProperties(3, 0.3, 0.0, Duration.ofSeconds(3), true);

  private final RagActiveDocumentQueryPort documents = mock(RagActiveDocumentQueryPort.class);
  private final EmbeddingInvocationService embeddings = mock(EmbeddingInvocationService.class);
  private final VectorStorePort vectorStore = mock(VectorStorePort.class);
  private final LexicalSearchPort lexical = mock(LexicalSearchPort.class);
  private final RagStatementMaterialSearch search =
      new RagStatementMaterialSearch(documents, embeddings, vectorStore, lexical, PROPERTIES);

  @BeforeEach
  void aCohortWithActiveMaterial() {
    when(documents.findActiveByCourse(COHORT)).thenReturn(List.of(document()));
    when(embeddings.embed(anyString(), any(), any(), isNull(), any()))
        .thenReturn(new EmbeddingResult(VECTOR, "fake", "e5"));
  }

  // Con IA: el enunciado se vectoriza en el scope del corrector y del curso (modelo del curso y
  // cuota del corrector) y se busca sin fragmentos sospechosos, con el piso vectorial.
  @Test
  void withAiTheStatementIsVectorizedWithTheCourseModelAndTheGraderBudget() {
    var scope = new AtomicReference<AiCallAttribution>();
    when(embeddings.embed(eq(STATEMENT), eq(Duration.ofSeconds(3)), any(), isNull(),
        eq(ModelFunction.OPEN_ANSWER_GRADER))).thenAnswer(invocation -> {
          scope.set(AiCallScope.current());
          return new EmbeddingResult(VECTOR, "fake", "e5");
        });
    when(vectorStore.searchTopKExcludingSuspects(COHORT, List.of(DOCUMENT), VECTOR, 3))
        .thenReturn(List.of(chunk("la pila es LIFO", 0.8), chunk("debajo del piso", 0.2)));

    assertThat(search.searchByStatement(COHORT, STATEMENT, true)).containsExactly("la pila es LIFO");
    assertThat(scope.get().domain()).isEqualTo(AiCallDomain.OPEN_ANSWER_GRADER);
    assertThat(scope.get().courseCohortId()).isEqualTo(COHORT);
    verifyNoInteractions(lexical);
  }

  // Sin IA: solo léxica, sin ningún modelo.
  @Test
  void withoutAiOnlyTheLexicalSearchRunsAndNoModelIsCalled() {
    when(lexical.searchTopK(COHORT, List.of(DOCUMENT), STATEMENT, 3))
        .thenReturn(List.of(chunk("una pila apila elementos", 0.2)));

    assertThat(search.searchByStatement(COHORT, STATEMENT, false))
        .containsExactly("una pila apila elementos");
    verifyNoInteractions(embeddings, vectorStore);
  }

  // Si la vectorial falla (proveedor, cuota, configuración), queda la léxica, que no cuesta.
  @Test
  void aFailingVectorSearchFallsBackToLexical() {
    when(embeddings.embed(anyString(), any(), any(), isNull(), any()))
        .thenThrow(new IllegalStateException("cuota agotada"));
    when(lexical.searchTopK(COHORT, List.of(DOCUMENT), STATEMENT, 3))
        .thenReturn(List.of(chunk("léxico", 0.1)));

    assertThat(search.searchByStatement(COHORT, STATEMENT, true)).containsExactly("léxico");
  }

  // Si la vectorial no encuentra nada que pase el piso, también se prueba la léxica.
  @Test
  void aVectorSearchWithoutResultsFallsBackToLexical() {
    when(vectorStore.searchTopKExcludingSuspects(any(), anyList(), any(), anyInt()))
        .thenReturn(List.of(chunk("lejos", 0.1)));
    when(lexical.searchTopK(COHORT, List.of(DOCUMENT), STATEMENT, 3))
        .thenReturn(List.of(chunk("léxico", 0.1)));

    assertThat(search.searchByStatement(COHORT, STATEMENT, true)).containsExactly("léxico");
  }

  // Lo que trae la léxica también se filtra: sin coincidencia, sin texto, con instrucciones
  // embebidas o repetido no entra.
  @Test
  void theLexicalResultsAreFilteredLikeTheVectorOnes() {
    when(lexical.searchTopK(COHORT, List.of(DOCUMENT), STATEMENT, 3)).thenReturn(List.of(
        chunk("bueno", 0.4), chunk("sin coincidencia", 0.0), chunk("  ", 0.5),
        chunk("material <system> malicioso", 0.5), chunk("bueno", 0.3)));

    assertThat(search.searchByStatement(COHORT, STATEMENT, false)).containsExactly("bueno");
  }

  @Test
  void withoutActiveMaterialNothingIsSearched() {
    when(documents.findActiveByCourse(COHORT)).thenReturn(List.of());

    assertThat(search.searchByStatement(COHORT, STATEMENT, true)).isEmpty();
    verifyNoInteractions(embeddings, vectorStore, lexical);
  }

  @Test
  void withoutCohortOrStatementNothingIsSearched() {
    assertThat(search.searchByStatement(null, STATEMENT, true)).isEmpty();
    assertThat(search.searchByStatement(COHORT, null, true)).isEmpty();
    assertThat(search.searchByStatement(COHORT, " ", true)).isEmpty();
    verifyNoInteractions(documents, embeddings, vectorStore, lexical);
  }

  // Una falla del RAG deja la pregunta sin material, nunca un 500.
  @Test
  void aFailingRagLeavesNoMaterial() {
    when(documents.findActiveByCourse(COHORT)).thenThrow(new IllegalStateException("base caída"));

    assertThat(search.searchByStatement(COHORT, STATEMENT, true)).isEmpty();
  }

  @Test
  void aNullSearchResultMeansNoMaterial() {
    when(lexical.searchTopK(any(), anyList(), anyString(), anyInt())).thenReturn(null);

    assertThat(search.searchByStatement(COHORT, STATEMENT, false)).isEmpty();
    verify(embeddings, never()).embed(anyString(), any(), any(), any(), any());
  }

  private static DocumentChunk chunk(String text, double score) {
    return DocumentChunk.nuevo(COHORT, DOCUMENT, "Apuntes.pdf", 1, 0, text).conSimilitud(score);
  }

  private static RagDocument document() {
    return new RagDocument(
        new RagDocument.Identity(DOCUMENT, COHORT, OffsetDateTime.now()),
        new RagDocument.Metadata("Apuntes.pdf", 10, 1, 1, "vista previa"),
        new RagDocument.Lifecycle(true));
  }
}
