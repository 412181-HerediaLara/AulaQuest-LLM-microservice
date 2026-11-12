package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.LexicalSearchPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialRetrievalPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagModality;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RetrievalQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** LLM-EP09-H10 (T8/T10): el puerto unificado despacha a léxico o vectorial. */
class RagRetrievalServiceTest {

  private final VectorStorePort vectorStore = mock(VectorStorePort.class);
  private final LexicalSearchPort lexicalSearch = mock(LexicalSearchPort.class);
  private final UUID cohort = UUID.randomUUID();
  private final UUID documentId = UUID.randomUUID();
  private final List<UUID> docs = List.of(documentId);

  private RagRetrievalService service(boolean excludeSuspects) {
    SupportPolicyPort policies =
        new SupportPolicyPort() {
          @Override
          public SupportPolicy current() {
            return new SupportPolicy(0.0, 5, 1);
          }

          @Override
          public boolean excludeSuspectChunks() {
            return excludeSuspects;
          }
        };
    return new RagRetrievalService(vectorStore, lexicalSearch, policies, new RagMetrics());
  }

  @Test
  void dispatchesToTheVectorStoreWhenTheQueryCarriesAVector() {
    when(vectorStore.searchTopK(any(), anyList(), any(), anyInt()))
        .thenReturn(List.of(DocumentChunk.nuevo(cohort, documentId, "doc.pdf", 1, 0, "texto")));

    MaterialRetrievalPort.RetrievalResult result =
        service(false).retrieve(cohort, docs, new RetrievalQuery("pregunta", new float[4], 5));

    assertThat(result.modality()).isEqualTo(RagModality.CON_IA);
    verify(vectorStore).searchTopK(eq(cohort), eq(docs), any(), eq(5));
    verify(lexicalSearch, never()).searchTopK(any(), anyList(), anyString(), anyInt());
  }

  @Test
  void aVectorSearchWithNothingComparableAnswersLexicallyWhileTheIndexIsRebuilt() {
    DocumentChunk hit = DocumentChunk.nuevo(cohort, documentId, "doc.pdf", 1, 0, "texto");
    when(vectorStore.searchTopK(any(), anyList(), any(), anyInt())).thenReturn(List.of());
    when(lexicalSearch.searchTopK(any(), anyList(), anyString(), anyInt())).thenReturn(List.of(hit));

    MaterialRetrievalPort.RetrievalResult result =
        service(false).retrieve(cohort, docs, new RetrievalQuery("pregunta", new float[4], 5));

    assertThat(result.modality()).isEqualTo(RagModality.SIN_IA);
    assertThat(result.chunks()).containsExactly(hit);
  }

  @Test
  void anEmptyVectorSearchStaysDenseWhenTheLexicalOneFindsNothingEither() {
    when(vectorStore.searchTopK(any(), anyList(), any(), anyInt())).thenReturn(List.of());
    when(lexicalSearch.searchTopK(any(), anyList(), anyString(), anyInt())).thenReturn(List.of());

    MaterialRetrievalPort.RetrievalResult result =
        service(false).retrieve(cohort, docs, new RetrievalQuery("pregunta", new float[4], 5));

    assertThat(result.modality()).isEqualTo(RagModality.CON_IA);
    assertThat(result.chunks()).isEmpty();
  }

  @Test
  void dispatchesToTheLexicalSearchWhenTheQueryHasNoVector() {
    DocumentChunk hit = DocumentChunk.nuevo(cohort, documentId, "doc.pdf", 1, 0, "texto");
    when(lexicalSearch.searchTopK(any(), anyList(), anyString(), anyInt())).thenReturn(List.of(hit));

    MaterialRetrievalPort.RetrievalResult result =
        service(false).retrieve(cohort, docs, new RetrievalQuery("pregunta", null, 5));

    assertThat(result.modality()).isEqualTo(RagModality.SIN_IA);
    assertThat(result.chunks()).containsExactly(hit);
    verify(lexicalSearch).searchTopK(cohort, docs, "pregunta", 5);
    // Paso 6 del léxico: la búsqueda con cualquier término es solo del corrector.
    verify(lexicalSearch, never()).searchAnyTermTopK(any(), anyList(), anyString(), anyInt());
    verify(vectorStore, never()).searchTopK(any(), anyList(), any(), anyInt());
  }

  @Test
  void honorsTheSuspectChunkExclusionOnTheVectorPath() {
    when(vectorStore.searchTopKExcludingSuspects(any(), anyList(), any(), anyInt()))
        .thenReturn(List.of());

    service(true).retrieve(cohort, docs, new RetrievalQuery("pregunta", new float[4], 5));

    verify(vectorStore).searchTopKExcludingSuspects(any(), anyList(), any(), anyInt());
    verify(vectorStore, never()).searchTopK(any(), anyList(), any(), anyInt());
  }

  @Test
  void keepsTheLegacyVectorSignature() {
    when(vectorStore.searchTopK(any(), anyList(), any(), anyInt())).thenReturn(List.of());

    assertThat(service(false).retrieve(cohort, docs, new float[4], 5)).isEmpty();
    verify(vectorStore).searchTopK(any(), anyList(), any(), anyInt());
  }

  @Test
  void propagatesRetrievalFailures() {
    when(vectorStore.searchTopK(any(), anyList(), any(), anyInt()))
        .thenThrow(new IllegalStateException("db caída"));

    assertThatThrownBy(
            () ->
                service(false)
                    .retrieve(cohort, docs, new RetrievalQuery("pregunta", new float[4], 5)))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void discardsCoverAndTableOfContentsFromRetrievedResults() {
    DocumentChunk cover = DocumentChunk.nuevo(
        cohort, documentId, "doc.pdf", 1, 0,
        "Universidad Tecnológica Nacional\nCátedra Programación\nAño 2024");
    DocumentChunk realContent = DocumentChunk.nuevo(
        cohort, documentId, "doc.pdf", 2, 0, "contenido pedagógico relevante");

    when(vectorStore.searchTopK(any(), anyList(), any(), anyInt()))
        .thenReturn(List.of(cover, realContent));

    MaterialRetrievalPort.RetrievalResult result =
        service(false).retrieve(cohort, docs, new RetrievalQuery("pregunta", new float[4], 5));

    assertThat(result.chunks()).containsExactly(realContent);
  }

  @Test
  void propagatesLexicalRetrievalFailures() {
    when(lexicalSearch.searchTopK(any(), anyList(), anyString(), anyInt()))
        .thenThrow(new IllegalStateException("error léxico"));

    assertThatThrownBy(
            () ->
                service(false)
                    .retrieve(cohort, docs, new RetrievalQuery("pregunta", null, 5)))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void threeArgumentConstructorDefaultsToEmptyLexicalSearch() {
    SupportPolicyPort policies = mock(SupportPolicyPort.class);
    RagMetrics metrics = new RagMetrics();
    var threeArgs = new RagRetrievalService(vectorStore, policies, metrics);
    when(vectorStore.searchTopK(any(), anyList(), any(), anyInt())).thenReturn(List.of());

    var result = threeArgs.retrieve(cohort, docs, new RetrievalQuery("pregunta", null, 5));
    assertThat(result.chunks()).isEmpty();
  }
}
