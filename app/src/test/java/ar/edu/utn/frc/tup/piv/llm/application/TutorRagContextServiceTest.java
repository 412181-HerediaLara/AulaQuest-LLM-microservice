package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagUnitOrderQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TutorRagContextPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.TutorRagContextService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.RagQueryService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportAssessment;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

/** #3961: el contexto RAG para el tutor usa la recuperación por cohorte existente y la misma
 * política de respaldo que el chat. */
class TutorRagContextServiceTest {
  private final RagDocumentRepository documents = mock(RagDocumentRepository.class);
  private final EmbeddingInvocationService embeddings = mock(EmbeddingInvocationService.class);
  private final VectorStorePort vectorStore = mock(VectorStorePort.class);
  private final UUID cohort = UUID.randomUUID();
  private final UUID documentId = UUID.randomUUID();
  private boolean excludeSuspect;
  private TutorRagContextPort port;

  @BeforeEach
  void setUp() {
    when(documents.findActiveByCourse(cohort))
        .thenReturn(
            List.of(
                new RagDocument(
                    new RagDocument.Identity(documentId, cohort, OffsetDateTime.now()),
                    new RagDocument.Metadata("apunte.pdf", 10, 1, 1, "p"),
                    new RagDocument.Lifecycle(true))));
    when(embeddings.embed(anyString(), any()))
        .thenReturn(new EmbeddingResult(new float[4], "fake", "m"));
    SupportPolicyPort policies =
        new SupportPolicyPort() {
          @Override
          public SupportPolicy current() {
            return new SupportPolicy(0.7, 3, 2);
          }

          @Override
          public boolean excludeSuspectChunks() {
            return excludeSuspect;
          }
        };
    port =
        new TutorRagContextService(new RagQueryService(documents, embeddings, vectorStore), policies);
  }

  private static final int RERANK_OVERFETCH_FACTOR = 3;
  private static final int MAX_RERANK_CANDIDATES = 50;

  private DocumentChunk chunk(int page, double score) {
    return DocumentChunk.nuevo(cohort, documentId, "apunte.pdf", page, page, "texto " + page)
        .conSimilitud(score);
  }

  private static int candidates(int targetK) {
    return Math.min(
        MAX_RERANK_CANDIDATES,
        Math.max(targetK, targetK * RERANK_OVERFETCH_FACTOR));
  }

  @Test
  void withSupportReturnsTheEvidenceWithItsCitations() {
    when(vectorStore.searchTopK(any(), any(), any(), anyInt()))
        .thenReturn(List.of(chunk(1, 0.9), chunk(2, 0.8), chunk(3, 0.2)));

    var context = port.contextFor(cohort, "¿qué es un AVL?");

    assertThat(context.support()).isInstanceOf(SupportAssessment.Supported.class);
    assertThat(context.materialFound()).isTrue();
    assertThat(context.fragments()).extracting(DocumentChunk::pageNumber).containsExactly(1, 2);
    assertThat(context.citations())
        .extracting(TutorRagContextPort.Citation::pageNumber)
        .containsExactly(1, 2);
    verify(vectorStore).searchTopK(eq(cohort), eq(List.of(documentId)), any(), eq(candidates(3)));
  }

  @Test
  void withoutSupportNothingIsHandedToTheTutor() {
    when(vectorStore.searchTopK(any(), any(), any(), anyInt()))
        .thenReturn(List.of(chunk(1, 0.9), chunk(2, 0.1)));

    var context = port.contextFor(cohort, "¿qué es un AVL?");

    assertThat(context.support()).isEqualTo(new SupportAssessment.InsufficientSupport(1, 2));
    assertThat(context.fragments()).isEmpty();
    assertThat(context.citations()).isEmpty();
    assertThat(context.materialFound()).isTrue();
  }

  @Test
  void withoutSupportTheNearbyChunksComeByScoreWithoutNaN() {
    when(vectorStore.searchTopK(any(), any(), any(), anyInt()))
        .thenReturn(List.of(chunk(1, 0.4), chunk(2, Double.NaN), chunk(3, 0.6)));

    var context = port.contextFor(cohort, "hola");

    assertThat(context.support().supported()).isFalse();
    assertThat(context.nearby()).extracting(DocumentChunk::pageNumber).containsExactly(3, 1);
  }

  @Test
  void allChunksBelowThresholdAreNearbyButDoNotCountAsMaterialFound() {
    when(vectorStore.searchTopK(any(), any(), any(), anyInt()))
        .thenReturn(List.of(chunk(1, 0.4), chunk(2, 0.6), chunk(3, 0.2)));

    var context = port.contextFor(cohort, "hola");

    assertThat(context.materialFound()).isFalse();
    assertThat(context.nearby()).extracting(DocumentChunk::pageNumber).containsExactly(2, 1, 3);
  }

  @Test
  void withSupportThereAreNoNearbyChunks() {
    when(vectorStore.searchTopK(any(), any(), any(), anyInt()))
        .thenReturn(List.of(chunk(1, 0.9), chunk(2, 0.8)));

    assertThat(port.contextFor(cohort, "¿qué es un AVL?").nearby()).isEmpty();
  }

  @Test
  void aCohortWithoutMaterialOrAFailedEmbeddingIsInsufficientSupport() {
    UUID otherCohort = UUID.randomUUID();
    when(documents.findActiveByCourse(otherCohort)).thenReturn(List.of());

    assertThat(port.contextFor(otherCohort, "pregunta").support().supported()).isFalse();
    assertThat(port.contextFor(otherCohort, "pregunta").materialFound()).isFalse();

    when(embeddings.embed(anyString(), any())).thenThrow(new EmbeddingTimeoutException("t"));
    assertThat(port.contextFor(cohort, "pregunta").support())
        .isEqualTo(new SupportAssessment.InsufficientSupport(0, 2));
  }

  @Test
  void theSuspectChunkExclusionIsRespected() {
    excludeSuspect = true;
    when(vectorStore.searchTopKExcludingSuspects(any(), any(), any(), anyInt())).thenReturn(List.of());

    port.contextFor(cohort, "pregunta");

    verify(vectorStore).searchTopKExcludingSuspects(eq(cohort), eq(List.of(documentId)), any(), eq(candidates(3)));
  }

  @Test
  void theExistingAgentQueryKeepsItsOwnThresholdAndDefaultTopK() {
    var ragQuery = new RagQueryService(documents, embeddings, vectorStore);
    when(vectorStore.searchTopK(any(), any(), any(), anyInt()))
        .thenReturn(List.of(chunk(1, 0.9), chunk(2, 0.1)));

    assertThat(ragQuery.queryCohortContext(cohort, "pregunta", 0))
        .extracting(DocumentChunk::pageNumber)
        .containsExactly(1);
    verify(vectorStore).searchTopK(eq(cohort), eq(List.of(documentId)), any(), eq(candidates(4)));
    assertThat(ragQuery.retrieveCohortContext(cohort, "pregunta", 0, false)).isEmpty();
    assertThat(ragQuery.retrieveCohortContext(null, "pregunta", 3, false)).isEmpty();
  }

  /** Revisión del PR #56: el refactor de RagQueryService mantiene el manejo de una búsqueda que
   * devuelve null (antes y después: lista vacía, sin NPE), en los dos métodos. */
  @Test
  void aNullSearchResultIsStillAnEmptyContextInBothQueries() {
    var ragQuery = new RagQueryService(documents, embeddings, vectorStore);
    when(vectorStore.searchTopK(any(), any(), any(), anyInt())).thenReturn(null);

    assertThat(ragQuery.queryCohortContext(cohort, "pregunta", 3)).isEmpty();
    assertThat(ragQuery.retrieveCohortContext(cohort, "pregunta", 3, false)).isEmpty();
    assertThat(port.contextFor(cohort, "pregunta").support().supported()).isFalse();
  }

  @Test
  void knownSectionRetrievesCohortContextWithResolvedOrder() {
    RagUnitOrderQueryPort unitOrders = mock(RagUnitOrderQueryPort.class);
    UUID sectionId = UUID.randomUUID();
    when(unitOrders.findUnitOrder(cohort, sectionId)).thenReturn(OptionalInt.of(2));
    when(vectorStore.searchTopKUpToUnit(any(), any(), any(), anyInt(), anyBoolean(), anyInt()))
        .thenReturn(List.of(chunk(1, 0.9), chunk(2, 0.8)));

    var contextService =
        new TutorRagContextService(
            new RagQueryService(documents, embeddings, vectorStore),
            new SupportPolicyPort() {
              @Override
              public SupportPolicy current() {
                return new SupportPolicy(0.7, 3, 2);
              }

              @Override
              public boolean excludeSuspectChunks() {
                return false;
              }
            },
            unitOrders,
            true);

    var context = contextService.contextFor(cohort, sectionId, "¿qué es un AVL?");

    assertThat(context.support()).isInstanceOf(SupportAssessment.Supported.class);
    verify(unitOrders).findUnitOrder(cohort, sectionId);
    verify(vectorStore)
        .searchTopKUpToUnit(eq(cohort), eq(List.of(documentId)), any(), eq(candidates(3)), eq(false), eq(2));
    verify(vectorStore, never()).searchTopK(any(), any(), any(), anyInt());
  }

  @Test
  void unitScopeDisabledIgnoresSectionAndSearchesWholeCourse() {
    RagUnitOrderQueryPort unitOrders = mock(RagUnitOrderQueryPort.class);
    UUID sectionId = UUID.randomUUID();
    when(vectorStore.searchTopK(any(), any(), any(), anyInt()))
        .thenReturn(List.of(chunk(1, 0.9), chunk(2, 0.8)));

    var contextService =
        new TutorRagContextService(
            new RagQueryService(documents, embeddings, vectorStore),
            new SupportPolicyPort() {
              @Override
              public SupportPolicy current() {
                return new SupportPolicy(0.7, 3, 2);
              }

              @Override
              public boolean excludeSuspectChunks() {
                return false;
              }
            },
            unitOrders,
            false);

    var context = contextService.contextFor(cohort, sectionId, "¿qué es un AVL?");

    assertThat(context.support()).isInstanceOf(SupportAssessment.Supported.class);
    verifyNoInteractions(unitOrders);
    verify(vectorStore, never())
        .searchTopKUpToUnit(any(), any(), any(), anyInt(), anyBoolean(), anyInt());
    verify(vectorStore).searchTopK(eq(cohort), eq(List.of(documentId)), any(), eq(candidates(3)));
  }

  @Test
  void unknownSectionFallsBackToFourArgumentRetrievalWithoutOrder() {
    RagUnitOrderQueryPort unitOrders = mock(RagUnitOrderQueryPort.class);
    UUID unknownSection = UUID.randomUUID();
    when(unitOrders.findUnitOrder(cohort, unknownSection)).thenReturn(OptionalInt.empty());
    when(vectorStore.searchTopK(any(), any(), any(), anyInt()))
        .thenReturn(List.of(chunk(1, 0.9), chunk(2, 0.8)));

    var contextService =
        new TutorRagContextService(
            new RagQueryService(documents, embeddings, vectorStore),
            new SupportPolicyPort() {
              @Override
              public SupportPolicy current() {
                return new SupportPolicy(0.7, 3, 2);
              }

              @Override
              public boolean excludeSuspectChunks() {
                return false;
              }
            },
            unitOrders,
            true);

    var context = contextService.contextFor(cohort, unknownSection, "¿qué es un AVL?");

    assertThat(context.support()).isInstanceOf(SupportAssessment.Supported.class);
    verify(unitOrders).findUnitOrder(cohort, unknownSection);
    verify(vectorStore).searchTopK(eq(cohort), eq(List.of(documentId)), any(), eq(candidates(3)));
    verify(vectorStore, never())
        .searchTopKUpToUnit(any(), any(), any(), anyInt(), anyBoolean(), anyInt());
  }

  @Test
  void databaseFailureFallsBackToFourArgumentRetrievalWithoutPropagating() {
    RagUnitOrderQueryPort unitOrders = mock(RagUnitOrderQueryPort.class);
    UUID sectionId = UUID.randomUUID();
    when(unitOrders.findUnitOrder(cohort, sectionId))
        .thenThrow(new DataAccessResourceFailureException("DB down"));
    when(vectorStore.searchTopK(any(), any(), any(), anyInt()))
        .thenReturn(List.of(chunk(1, 0.9), chunk(2, 0.8)));

    var contextService =
        new TutorRagContextService(
            new RagQueryService(documents, embeddings, vectorStore),
            new SupportPolicyPort() {
              @Override
              public SupportPolicy current() {
                return new SupportPolicy(0.7, 3, 2);
              }

              @Override
              public boolean excludeSuspectChunks() {
                return false;
              }
            },
            unitOrders,
            true);

    var context = contextService.contextFor(cohort, sectionId, "¿qué es un AVL?");

    assertThat(context.support()).isInstanceOf(SupportAssessment.Supported.class);
    verify(unitOrders).findUnitOrder(cohort, sectionId);
    verify(vectorStore).searchTopK(eq(cohort), eq(List.of(documentId)), any(), eq(candidates(3)));
    verify(vectorStore, never())
        .searchTopKUpToUnit(any(), any(), any(), anyInt(), anyBoolean(), anyInt());
  }

  @Test
  void nullSectionDoesNotConsultPortAndFallsBackToFourArgumentRetrieval() {
    RagUnitOrderQueryPort unitOrders = mock(RagUnitOrderQueryPort.class);
    when(vectorStore.searchTopK(any(), any(), any(), anyInt()))
        .thenReturn(List.of(chunk(1, 0.9), chunk(2, 0.8)));

    var contextService =
        new TutorRagContextService(
            new RagQueryService(documents, embeddings, vectorStore),
            new SupportPolicyPort() {
              @Override
              public SupportPolicy current() {
                return new SupportPolicy(0.7, 3, 2);
              }

              @Override
              public boolean excludeSuspectChunks() {
                return false;
              }
            },
            unitOrders,
            true);

    var context = contextService.contextFor(cohort, null, "¿qué es un AVL?");

    assertThat(context.support()).isInstanceOf(SupportAssessment.Supported.class);
    verify(unitOrders, never()).findUnitOrder(any(), any());
    verify(vectorStore).searchTopK(eq(cohort), eq(List.of(documentId)), any(), eq(candidates(3)));
    verify(vectorStore, never())
        .searchTopKUpToUnit(any(), any(), any(), anyInt(), anyBoolean(), anyInt());
  }

  @Test
  void twoArgumentConstructorDoesNotResolveUnitOrder() {
    UUID sectionId = UUID.randomUUID();
    when(vectorStore.searchTopK(any(), any(), any(), anyInt()))
        .thenReturn(List.of(chunk(1, 0.9), chunk(2, 0.8)));

    // port uses the 2-argument constructor from setUp()
    var context = port.contextFor(cohort, sectionId, "¿qué es un AVL?");

    assertThat(context.support()).isInstanceOf(SupportAssessment.Supported.class);
    verify(vectorStore).searchTopK(eq(cohort), eq(List.of(documentId)), any(), eq(candidates(3)));
    verify(vectorStore, never())
        .searchTopKUpToUnit(any(), any(), any(), anyInt(), anyBoolean(), anyInt());
  }
}
