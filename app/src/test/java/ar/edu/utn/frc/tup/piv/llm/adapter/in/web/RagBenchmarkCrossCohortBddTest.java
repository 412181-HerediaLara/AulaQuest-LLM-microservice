package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagBenchmarkRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagBenchmarkService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagBenchmarkCase;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * HU #3999, tarea #4007, escenario 3 — cruce entre cohortes. Con Postgres real no se puede provocar:
 * el filtro por cohorte está en el SQL del vector store (#675). Acá el endpoint y el runner son los
 * reales y solo el vector store devuelve un fragmento ajeno, para probar que la corrida falla y
 * señala la consulta. Sin contexto de Spring: no abre conexiones de Postgres.
 */
@DisplayName("#4007 — 3. Un cruce entre cohortes hace fallar la corrida y señala la consulta")
class RagBenchmarkCrossCohortBddTest {
  private static final UUID COHORT = UUID.randomUUID();
  private static final UUID OTHER_COHORT = UUID.randomUUID();

  @Test
  void unCruceEntreCohortesHaceFallarLaCorrida() throws Exception {
    // Dado: dos consultas; la segunda recupera un fragmento de otra cohorte.
    UUID document = UUID.randomUUID();
    RagBenchmarkCase limpia =
        new RagBenchmarkCase(UUID.randomUUID(), COHORT, "¿Qué es una pila?", document, null, 1, false, true);
    RagBenchmarkCase filtrada =
        new RagBenchmarkCase(UUID.randomUUID(), COHORT, "¿Qué es una cola?", document, null, 1, false, true);
    RagBenchmarkCase nuncaEvaluada =
        new RagBenchmarkCase(UUID.randomUUID(), COHORT, "¿Qué es un árbol?", document, null, 1, false, true);
    RagBenchmarkRepository repository = mock(RagBenchmarkRepository.class);
    when(repository.findActiveCases(COHORT)).thenReturn(List.of(limpia, filtrada, nuncaEvaluada));
    RagDocumentRepository documents = mock(RagDocumentRepository.class);
    when(documents.findActiveByCourse(COHORT))
        .thenReturn(
            List.of(
                new RagDocument(
                    new RagDocument.Identity(document, COHORT, OffsetDateTime.now()),
                    new RagDocument.Metadata("apunte.pdf", 10, 1, 1, "preview"),
                    new RagDocument.Lifecycle(true))));
    EmbeddingInvocationService embeddings = mock(EmbeddingInvocationService.class);
    when(embeddings.embedWithCourseModel(any(), anyString(), any()))
        .thenReturn(new EmbeddingResult(new float[] {1f, 0f}, "fake", "fake-embedding"));
    VectorStorePort vectorStore = mock(VectorStorePort.class);
    DocumentChunk propio =
        DocumentChunk.nuevo(COHORT, document, "apunte.pdf", 1, 0, "Una pila es LIFO.").conSimilitud(0.9);
    DocumentChunk ajeno =
        DocumentChunk.nuevo(OTHER_COHORT, UUID.randomUUID(), "ajeno.pdf", 1, 0, "Material de otra cohorte.")
            .conSimilitud(0.95);
    when(vectorStore.searchTopK(eq(COHORT), any(), any(), anyInt()))
        .thenReturn(List.of(propio))
        .thenReturn(List.of(ajeno, propio));
    SupportPolicyPort policies = () -> new SupportPolicy(0.5, 8, 1);
    GoldenSetAuthorization authorization = mock(GoldenSetAuthorization.class);
    when(authorization.requirePermittedAdminOrService())
        .thenReturn(new CallerIdentity("admin-service", UUID.randomUUID(), "req-4007", null));
    RagBenchmarkService runner =
        new RagBenchmarkService(embeddings, vectorStore, policies, documents, repository, 8000L);
    ObjectMapper mapper =
        new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    MockMvc mvc =
        MockMvcBuilders.standaloneSetup(new RagBenchmarkController(runner, authorization,
            ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.TestCourseAuthorization.of(
                mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort.class))))
            .setControllerAdvice(new ApiExceptionHandler())
            .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper))
            .addPlaceholderValue("app.api.private-path", "/api/llm")
            .build();

    // Cuando: se corre el benchmark por el endpoint.
    JsonNode run =
        mapper.readTree(
            mvc.perform(
                    post("/api/llm/admin/rag/benchmark/runs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"course_cohort_id\":\"" + COHORT + "\"}"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());

    // Entonces: la corrida falla, se corta en la consulta filtrada y la señala.
    assertThat(run.path("cross_cohort_violations").asInt()).isEqualTo(1);
    assertThat(run.path("kpi_achieved").asBoolean()).isFalse();
    assertThat(run.path("total_cases").asInt()).isEqualTo(2);
    assertThat(run.path("details"))
        .filteredOn(detail -> detail.path("cross_cohort_violation").asBoolean())
        .extracting(detail -> detail.path("query_text").asText())
        .containsExactly("¿Qué es una cola?");
    assertThat(run.path("details").findValuesAsText("query_text")).doesNotContain("¿Qué es un árbol?");
  }
}
