package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.AgentMentionResolvedPayload;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Pruebas de AgentCitationBuilder y DTOs de citas enriquecidas")
class AgentCitationBuilderTest {

  private AgentMentionMetrics metrics;

  @BeforeEach
  void setUp() {
    metrics = new AgentMentionMetrics(new SimpleMeterRegistry());
  }

  @Test
  void buildsCitationsGroupedByPageWithPageTypeAndSimilarity() {
    UUID cohortId = UUID.randomUUID();
    UUID docId = UUID.randomUUID();
    DocumentChunk chunk1 = DocumentChunk.nuevo(
            cohortId, docId, "Apunte de Arquitectura", 1, 0,
            "Los controladores se ubican en la capa de adaptadores web.")
        .conSimilitud(0.85)
        .conClasificacion("TEXT", null);

    DocumentChunk chunk2HigherScoreSamePage = DocumentChunk.nuevo(
            cohortId, docId, "Apunte de Arquitectura", 1, 1,
            "La capa de adaptadores maneja protocolos HTTP y mensajes.")
        .conSimilitud(0.92)
        .conClasificacion("TEXT", null);

    List<AgentMentionService.Citation> citations = AgentCitationBuilder.build(
        List.of(chunk1, chunk2HigherScoreSamePage), "adaptadores", metrics);

    assertThat(citations).hasSize(1);
    AgentMentionService.Citation citation = citations.getFirst();
    assertThat(citation.documentId()).isEqualTo(docId);
    assertThat(citation.documentName()).isEqualTo("Apunte de Arquitectura");
    assertThat(citation.pageNumber()).isEqualTo(1);
    assertThat(citation.chunkIndex()).isEqualTo(1);
    assertThat(citation.pageType()).isEqualTo("TEXT");
    assertThat(citation.similarity()).isEqualTo(0.92);
  }

  @Test
  void defaultsDocumentNameWhenNull() {
    UUID cohortId = UUID.randomUUID();
    UUID docId = UUID.randomUUID();
    DocumentChunk chunkWithoutName = DocumentChunk.nuevo(
            cohortId, docId, null, 3, 0,
            "Contenido sin nombre de documento explícito.")
        .conSimilitud(0.88);

    List<AgentMentionService.Citation> citations = AgentCitationBuilder.build(
        List.of(chunkWithoutName), "contenido", metrics);

    assertThat(citations).hasSize(1);
    assertThat(citations.getFirst().documentName())
        .isEqualTo("Documento de la cátedra");
    assertThat(citations.getFirst().similarity()).isEqualTo(0.88);
  }

  @Test
  void backwardCompatibilityConstructorsForServiceCitation() {
    UUID docId = UUID.randomUUID();

    AgentMentionService.Citation legacy5 =
        new AgentMentionService.Citation(docId, "Doc", 1, 0, "Extracto");
    assertThat(legacy5.pageType()).isNull();
    assertThat(legacy5.similarity()).isNull();

    AgentMentionService.Citation legacy3 =
        new AgentMentionService.Citation("Doc", 1, "Extracto");
    assertThat(legacy3.documentId()).isNull();
    assertThat(legacy3.pageType()).isNull();
    assertThat(legacy3.similarity()).isNull();

    AgentMentionService.Citation full7 =
        new AgentMentionService.Citation(docId, "Doc", 1, 0, "Extracto", "CODE", 0.95);
    assertThat(full7.pageType()).isEqualTo("CODE");
    assertThat(full7.similarity()).isEqualTo(0.95);
  }

  @Test
  void backwardCompatibilityConstructorsForResolvedPayloadCitation() {
    UUID docId = UUID.randomUUID();

    AgentMentionResolvedPayload.Citation legacy5 =
        new AgentMentionResolvedPayload.Citation(docId, "Doc", 1, 0, "Extracto");
    assertThat(legacy5.pageType()).isNull();
    assertThat(legacy5.similarity()).isNull();

    AgentMentionResolvedPayload.Citation full7 =
        new AgentMentionResolvedPayload.Citation(docId, "Doc", 1, 0, "Extracto", "DIAGRAM", 0.89);
    assertThat(full7.pageType()).isEqualTo("DIAGRAM");
    assertThat(full7.similarity()).isEqualTo(0.89);
  }

  @Test
  void privateConstructorCoverage() throws Exception {
    Constructor<AgentCitationBuilder> constructor =
        AgentCitationBuilder.class.getDeclaredConstructor();
    constructor.setAccessible(true);
    try {
      AgentCitationBuilder instance = constructor.newInstance();
      assertThat(instance).isNotNull();
    } catch (InvocationTargetException e) {
      throw (Exception) e.getCause();
    }
  }
}
