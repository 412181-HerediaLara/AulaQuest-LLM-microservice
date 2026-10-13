package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PgVectorStoreAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * HU #3999, tarea #4007 — BDD sobre los endpoints del benchmark de Lara, con Postgres + pgvector
 * reales. Con el proveedor de embeddings fake una consulta idéntica al texto indexado tiene
 * similitud 1, así que el resultado es determinístico. El escenario del cruce entre cohortes está
 * en {@code RagBenchmarkCrossCohortBddTest}: con el SQL real no se puede provocar.
 */
@DisplayName("#4007 — Medir la calidad del RAG por los endpoints del benchmark")
class RagBenchmarkBddIT extends AbstractIntegrationIT {

  private static final String BENCHMARK = "/api/llm/admin/rag/benchmark";
  private static final String PILA = "Una pila es una estructura LIFO: el último en entrar sale primero.";
  private static final String COLA = "Una cola es una estructura FIFO: el primero en entrar sale primero.";
  private static final String ARBOL = "Un árbol binario de búsqueda ordena sus claves de izquierda a derecha.";

  @Autowired RagDocumentRepository documents;
  @Autowired PgVectorStoreAdapter vectorStore;
  @Autowired EmbeddingInvocationService embeddings;

  private final UUID cohort = UUID.randomUUID();

  // ---------------------------------------------------------------- Dado

  private UUID dadoMaterialIndexado(String fileName, String text) {
    UUID documentId = UUID.randomUUID();
    documents.save(
        new RagDocument(
            new RagDocument.Identity(documentId, cohort, OffsetDateTime.now()),
            new RagDocument.Metadata(fileName, 100, 1, 1, "preview"),
            new RagDocument.Lifecycle(true)),
        "pdf".getBytes(StandardCharsets.UTF_8));
    vectorStore.indexChunks(
        documentId,
        List.of(DocumentChunk.nuevo(cohort, documentId, fileName, 1, 0, text)),
        embeddings.embedBatch(List.of(text), Duration.ofSeconds(8)));
    return documentId;
  }

  private static MockHttpServletRequestBuilder asRagAdmin(MockHttpServletRequestBuilder request) {
    return request
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", "backoffice-service")
        .header("X-Service-Scopes", "llm.golden-set.manage")
        .header("X-Delegated-User", TEACHER.toString())
        .header("X-User-Roles", "ADMIN")
        .contentType(MediaType.APPLICATION_JSON);
  }

  private void dadoElCaso(String query, UUID expectedDocument) throws Exception {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("course_cohort_id", cohort.toString());
    body.put("query_text", query);
    if (expectedDocument == null) {
      body.put("expect_abstention", true);
    } else {
      body.put("expected_document_id", expectedDocument.toString());
      body.put("expected_page_number", 1);
    }
    mvc.perform(asRagAdmin(post(BENCHMARK + "/cases")).content(json.writeValueAsString(body)))
        .andExpect(status().isCreated());
  }

  // ---------------------------------------------------------------- Cuando

  private JsonNode cuandoSeCorreElBenchmark() throws Exception {
    return body(
        mvc.perform(
                asRagAdmin(post(BENCHMARK + "/runs"))
                    .content(
                        "{\"course_cohort_id\":\"" + cohort
                            + "\",\"min_score\":0.99,\"top_k\":8,\"min_chunks\":1}"))
            .andExpect(status().isOk()));
  }

  // ---------------------------------------------------------------- Escenarios

  @Test
  @DisplayName("1. Con el resultado esperado, la corrida muestra recall@3 y las tasas de cita y abstención")
  void unaCorridaExitosaMuestraRecallYTasas() throws Exception {
    UUID pila = dadoMaterialIndexado("pilas.pdf", PILA);
    UUID cola = dadoMaterialIndexado("colas.pdf", COLA);
    UUID arbol = dadoMaterialIndexado("arboles.pdf", ARBOL);
    dadoElCaso(PILA, pila);
    dadoElCaso(COLA, cola);
    dadoElCaso(ARBOL, arbol);
    dadoElCaso("¿Cuál es la mejor receta de empanadas salteñas?", null);

    JsonNode run = cuandoSeCorreElBenchmark();

    assertThat(run.path("total_cases").asInt()).isEqualTo(4);
    assertThat(run.path("recall_at_3").decimalValue()).isEqualByComparingTo("1.0");
    assertThat(run.path("citation_rate").decimalValue()).isEqualByComparingTo("0.75");
    assertThat(run.path("abstention_rate").decimalValue()).isEqualByComparingTo("0.25");
    assertThat(run.path("cross_cohort_violations").asInt()).isZero();
    assertThat(run.path("kpi_achieved").asBoolean()).isTrue();
    assertThat(run.path("details").findValuesAsText("success")).containsOnly("true");
    JsonNode stored =
        body(
            mvc.perform(asRagAdmin(get(BENCHMARK + "/runs/" + run.path("run_id").asText())))
                .andExpect(status().isOk()));
    assertThat(stored.path("recall_at_3").decimalValue()).isEqualByComparingTo("1.0");
  }

  @Test
  @DisplayName("2. Con un índice que no recupera lo esperado, el reporte marca el KPI como no cumplido")
  void unIndiceDegradadoNoCumpleElKpi() throws Exception {
    UUID pila = dadoMaterialIndexado("pilas.pdf", PILA);
    UUID cola = dadoMaterialIndexado("colas.pdf", COLA);
    dadoElCaso(PILA, pila);
    dadoElCaso(COLA, cola);
    // Paráfrasis que el índice no resuelve: el material está, pero no se recupera.
    dadoElCaso("¿Qué estructura saca primero lo último que se agregó?", pila);
    dadoElCaso("¿Qué estructura atiende en orden de llegada?", cola);

    JsonNode run = cuandoSeCorreElBenchmark();

    assertThat(run.path("recall_at_3").decimalValue()).isEqualByComparingTo("0.5");
    assertThat(run.path("kpi_achieved").asBoolean()).isFalse();
    assertThat(run.path("successful_cases").asInt()).isEqualTo(2);
    assertThat(run.path("details"))
        .filteredOn(detail -> !detail.path("success").asBoolean())
        .extracting(detail -> detail.path("query_text").asText())
        .containsExactlyInAnyOrder(
            "¿Qué estructura saca primero lo último que se agregó?",
            "¿Qué estructura atiende en orden de llegada?");
  }
}
