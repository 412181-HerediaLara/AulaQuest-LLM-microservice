package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagChatService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagQueryGuardrail;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagVersionActivationService;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** E2E del Shadow Indexing (US #3978): ingesta pasiva, detección por hash,
 * activación atómica e invalidación de caché (tareas #4604, #4605 y #4664). */
class RagShadowIndexingFlowIT extends AbstractIntegrationIT {
  @Autowired RagDocumentRepository documents;
  @Autowired RagVersionActivationService activation;
  @Autowired RagQueryGuardrail guardrail;

  @Test
  void activationSwitchesTheActiveVersionAndPurgesOnlyThatCohortsCache() {
    UUID cohort = UUID.randomUUID();
    UUID otherCohort = UUID.randomUUID();
    RagDocument v1 = material(cohort, "material.pdf", true);
    RagDocument v2 = material(cohort, "material.pdf", false);
    documents.saveMaterial(v1, source("cnt-1", 1), "hash-v1");
    documents.saveMaterial(v2, source("cnt-1", 2), "hash-v2");

    // Tarea #4605: la versión de reemplazo entra pasiva hasta la decisión docente.
    assertThat(documents.findById(v1.id()).orElseThrow().active()).isTrue();
    assertThat(documents.findById(v2.id()).orElseThrow().active()).isFalse();

    // CA2: la re-ingesta idéntica se detecta por cohorte + content_id + hash.
    assertThat(documents.findByContentAndHash(cohort, "cnt-1", "hash-v2"))
        .map(RagDocument::id)
        .contains(v2.id());
    assertThat(documents.findByContentAndHash(cohort, "cnt-1", "hash-inexistente")).isEmpty();

    // Caché de consultas sembrada para la cohorte que activa y para otra ajena.
    RagChatService.Response cached = cachedAnswer();
    String cohortKey = cohort + "|" + v1.id();
    String otherKey = otherCohort + "|" + UUID.randomUUID();
    guardrail.cacheResponse(cohortKey, "¿qué es Docker?", cached);
    guardrail.cacheResponse(otherKey, "¿qué es Docker?", cached);

    RagDocument activated = activation.activate(v2.id(), cohort);

    // CA1/CA4: switch atómico y caché de la cohorte purgada; la ajena intacta.
    assertThat(activated.active()).isTrue();
    assertThat(documents.findById(v1.id()).orElseThrow().active()).isFalse();
    assertThat(documents.findById(v2.id()).orElseThrow().active()).isTrue();
    assertThat(guardrail.getCachedResponse(cohortKey, "¿qué es Docker?")).isEmpty();
    assertThat(guardrail.getCachedResponse(otherKey, "¿qué es Docker?")).isPresent();

    // CA4 (invariante): nunca hay más de una versión activa del mismo material.
    Integer activeVersions =
        jdbc.queryForObject(
            "select count(*) from llm.rag_documents where course_cohort_id = ? and content_id = ?"
                + " and active = true",
            Integer.class,
            cohort,
            "cnt-1");
    assertThat(activeVersions).as("exactamente una versión activa por content_id").isEqualTo(1);
  }

  private RagDocument material(UUID cohort, String fileName, boolean active) {
    return new RagDocument(
        new RagDocument.Identity(UUID.randomUUID(), cohort, OffsetDateTime.now()),
        new RagDocument.Metadata(fileName, 100, 1, 3, "preview"),
        new RagDocument.Lifecycle(active));
  }

  private RagIngestionJob.Source source(String contentId, int version) {
    return new RagIngestionJob.Source(
        contentId, SourceType.FILE, "http://example.com/f.pdf", null, version, null);
  }

  private RagChatService.Response cachedAnswer() {
    return new RagChatService.Response(
        new RagChatService.Answer("respuesta", "OK", null),
        new RagChatService.Usage(0, false, "Profesor Tutor Pedagógico"),
        new RagChatService.Sources(List.of(), null));
  }
}
