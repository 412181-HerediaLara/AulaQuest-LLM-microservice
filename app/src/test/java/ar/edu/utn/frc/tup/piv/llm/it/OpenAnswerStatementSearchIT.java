package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PgVectorStoreAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.OpenAnswerJudgePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.RubricEvaluation;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * STATEMENT_SEARCH (registro 2026-10-23), contra PostgreSQL real con pgvector: una pregunta sin
 * origin busca su material en el RAG de la cohorte con el enunciado. En un curso con IA, búsqueda
 * vectorial con la cuota del corrector; sin IA, solo léxica y sin ningún modelo. Solo documentos
 * activos de la cohorte de la ruta. El modelo que evalúa con la rúbrica se simula.
 */
@TestPropertySource(properties = {
  "llm.open-answer.enabled=true",
  "llm.open-answer.ai.enabled=true"
})
class OpenAnswerStatementSearchIT extends AbstractIntegrationIT {

  private static final String SERVICE = "theoretical-challenge-service";
  private static final String SCOPE = "llm.open-answer.grade";
  private static final String GRADER = "open_answer_grader";
  // La búsqueda léxica exige todas las palabras del enunciado: el fragmento las tiene.
  private static final String STATEMENT = "¿Qué operaciones tiene una pila?";
  private static final String FRAGMENT =
      "Una pila tiene dos operaciones: apilar, que agrega arriba, y desapilar, que saca el ultimo.";
  private static final String ANSWER = "Apilar agrega un elemento y desapilar saca el ultimo.";
  private static final RubricEvaluation MET = new RubricEvaluation(
      true, 1.0, "Nombra las dos operaciones.", "fake-evaluator-v1", "open-answer-rubric-v1");

  @Autowired private EmbeddingInvocationService embeddings;
  @Autowired private PgVectorStoreAdapter vectorStore;
  @Autowired private RagDocumentRepository documents;
  @MockitoBean private OpenAnswerJudgePort judge;

  // Sin IA: la búsqueda es léxica, encuentra el material y no llama a ningún modelo.
  @Test
  void withoutAiTheLexicalSearchFindsTheMaterialWithoutAnyModel() throws Exception {
    UUID cohort = UUID.randomUUID();
    index(cohort, true);
    when(modes.modeOf(any())).thenReturn(CourseAiMode.NO_AI);

    mvc.perform(correction(cohort))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reference_kind").value("STATEMENT_SEARCH"))
        .andExpect(jsonPath("$.review_reason").value(org.hamcrest.Matchers.not("NO_SUPPORT")))
        .andExpect(jsonPath("$.coverage").isNumber())
        .andExpect(jsonPath("$.matched_terms").isNotEmpty())
        .andExpect(jsonPath("$.ai_outcome").value("NOT_APPLIED"))
        .andExpect(jsonPath("$.needs_review").value(true));

    assertThat(graderCalls(cohort)).as("ni embeddings ni modelo").isZero();
    verifyNoInteractions(judge);
  }

  // Con IA: el enunciado se vectoriza con la cuota del corrector y el material llega a la rúbrica.
  @Test
  void withAiTheVectorSearchFeedsTheRubricAndCountsForTheGrader() throws Exception {
    UUID cohort = UUID.randomUUID();
    index(cohort, true);
    when(modes.modeOf(any())).thenReturn(CourseAiMode.AI_ENABLED);
    when(judge.evaluate(any(), any(), anyList(), any(), any())).thenReturn(MET);

    mvc.perform(correction(cohort))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reference_kind").value("STATEMENT_SEARCH"))
        .andExpect(jsonPath("$.ai_outcome").value("APPLIED"))
        .andExpect(jsonPath("$.review_reason").value("RUBRIC_MET"));

    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<String>> references = ArgumentCaptor.forClass(List.class);
    verify(judge).evaluate(eq(STATEMENT), any(), references.capture(), eq(ANSWER), any());
    assertThat(references.getValue()).contains(FRAGMENT);
    assertThat(graderCalls(cohort)).as("el embedding del enunciado").isPositive();
  }

  // Solo documentos activos de la cohorte de la ruta: ni retirados ni de otra cohorte.
  @Test
  void neitherARetiredDocumentNorAnotherCohortIsUsed() throws Exception {
    UUID cohort = UUID.randomUUID();
    index(cohort, false);
    index(UUID.randomUUID(), true);
    when(modes.modeOf(any())).thenReturn(CourseAiMode.NO_AI);

    mvc.perform(correction(cohort))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reference_kind").value("NONE"))
        .andExpect(jsonPath("$.review_reason").value("NO_SUPPORT"));
  }

  private void index(UUID cohort, boolean active) {
    UUID document = UUID.randomUUID();
    documents.save(
        new RagDocument(
            new RagDocument.Identity(document, cohort, OffsetDateTime.now()),
            new RagDocument.Metadata("apuntes-pila.pdf", 10, 1, 1, "pila"),
            new RagDocument.Lifecycle(active)),
        "pdf".getBytes());
    vectorStore.indexChunks(
        document,
        List.of(DocumentChunk.nuevo(cohort, document, "apuntes-pila.pdf", 1, 0, FRAGMENT)),
        List.of(embeddings.embed(FRAGMENT, Duration.ofSeconds(5))));
  }

  private int graderCalls(UUID cohort) {
    return jdbc.queryForObject(
        "select count(*) from llm.ai_call_log where course_cohort_id = ? and domain = ?",
        Integer.class, cohort, GRADER);
  }

  private MockHttpServletRequestBuilder correction(UUID cohort) throws Exception {
    var body = json.createObjectNode()
        .put("question_statement", STATEMENT)
        .put("student_answer", ANSWER);
    return GatewayHeaders.serviceAs(SERVICE, SCOPE)
        .apply(post("/api/llm/v1/courses/" + cohort + "/open-answer-corrections"))
        .header("X-Request-Id", "req-open-answer-statement-it")
        .header("traceparent", "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01")
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(body));
  }
}
