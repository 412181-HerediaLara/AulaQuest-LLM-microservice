package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagBenchmarkService;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.OrganizationScopeUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagBenchmarkCase;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagBenchmarkRun;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagCaseResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Borde HTTP del benchmark RAG: corrida, consulta, carga de casos y errores. */
class RagBenchmarkControllerTest {
  private static final String URL = "/api/llm/admin/rag/benchmark";
  private static final UUID COHORT = UUID.randomUUID();

  private RagBenchmarkService service;
  private final CourseAuthorization courses = mock(CourseAuthorization.class);
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    service = mock(RagBenchmarkService.class);
    GoldenSetAuthorization authorization = mock(GoldenSetAuthorization.class);
    when(authorization.requirePermittedAdminOrService())
        .thenReturn(new CallerIdentity("admin-service", UUID.randomUUID(), "req-1", null));
    mvc =
        MockMvcBuilders.standaloneSetup(new RagBenchmarkController(service, authorization, courses))
            .setControllerAdvice(new ApiExceptionHandler())
            .addPlaceholderValue("app.api.private-path", "/api/llm")
            .build();
  }

  private static RagBenchmarkRun run(boolean kpiAchieved) {
    RagCaseResult detail =
        new RagCaseResult(
            UUID.randomUUID(), "consulta", true, 1, false, false, List.of(UUID.randomUUID()));
    return new RagBenchmarkRun(
        UUID.randomUUID(),
        COHORT,
        OffsetDateTime.parse("2026-10-06T17:15:00Z"),
        1,
        1,
        new BigDecimal("1.0000"),
        new BigDecimal("1.0000"),
        BigDecimal.ZERO,
        0,
        kpiAchieved,
        List.of(detail));
  }

  @Test
  void aCohortOutsideTheCallerOrganizationIsAGeneric404BeforeRunningOrStoring() throws Exception {
    doThrow(new OrganizationScopeUnavailableException()).when(courses)
        .requireDelegatedPermission(eq(COHORT), any());

    mvc.perform(post(URL + "/runs").contentType(MediaType.APPLICATION_JSON)
            .content("{\"course_cohort_id\":\"" + COHORT + "\"}"))
        .andExpect(status().isNotFound());
    mvc.perform(post(URL + "/cases").contentType(MediaType.APPLICATION_JSON)
            .content("{\"course_cohort_id\":\"" + COHORT + "\",\"query_text\":\"consulta\","
                + "\"expect_abstention\":true}"))
        .andExpect(status().isNotFound());

    verifyNoInteractions(service);
  }

  @Test
  void bothCourseRoutesCheckTheCohortOfTheBody() throws Exception {
    when(service.execute(eq(COHORT), any(), any(), any(), any())).thenReturn(run(true));

    mvc.perform(post(URL + "/runs").contentType(MediaType.APPLICATION_JSON)
            .content("{\"course_cohort_id\":\"" + COHORT + "\"}"))
        .andExpect(status().isOk());

    verify(courses).requireDelegatedPermission(eq(COHORT), any());
  }

  @Test
  void postRunReturnsTheKpisWithSnakeCaseWireNames() throws Exception {
    when(service.execute(eq(COHORT), any(), any(), any(), any())).thenReturn(run(true));

    mvc.perform(
            post(URL + "/runs")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"course_cohort_id\":\"" + COHORT + "\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.run_id").exists())
        .andExpect(jsonPath("$.course_cohort_id").value(COHORT.toString()))
        .andExpect(jsonPath("$.recall_at_3").value(1.0))
        .andExpect(jsonPath("$.citation_rate").value(1.0))
        .andExpect(jsonPath("$.abstention_rate").value(0.0))
        .andExpect(jsonPath("$.cross_cohort_violations").value(0))
        .andExpect(jsonPath("$.kpi_achieved").value(true))
        .andExpect(jsonPath("$.summary").exists())
        .andExpect(jsonPath("$.details[0].rank_found").value(1))
        .andExpect(jsonPath("$.details[0].retrieved_chunk_ids").isArray())
        .andExpect(jsonPath("$.recallAt3").doesNotExist())
        .andExpect(jsonPath("$.kpiAchieved").doesNotExist());
  }

  @Test
  void postRunMapsTheSnakeCasePolicyIntoTheSupportPolicy() throws Exception {
    when(service.execute(eq(COHORT), any(), any(), any(), any())).thenReturn(run(false));

    mvc.perform(
            post(URL + "/runs")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"course_cohort_id\":\""
                        + COHORT
                        + "\",\"min_score\":0.35,\"top_k\":4,\"min_chunks\":2}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.summary").value(org.hamcrest.Matchers.containsString("No cumple")));

    ArgumentCaptor<SupportPolicy> captor = ArgumentCaptor.forClass(SupportPolicy.class);
    verify(service).execute(eq(COHORT), captor.capture(), any(), any(), any());
    SupportPolicy captured = captor.getValue();
    assertThat(captured.minScore()).isEqualTo(0.35);
    assertThat(captured.topK()).isEqualTo(4);
    assertThat(captured.minChunks()).isEqualTo(2);
  }

  @Test
  void postRunWithOnlyMinScoreUsesTheDefaultK() throws Exception {
    when(service.execute(eq(COHORT), any(), any(), any(), any())).thenReturn(run(true));

    mvc.perform(
            post(URL + "/runs")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"course_cohort_id\":\"" + COHORT + "\",\"min_score\":0.5}"))
        .andExpect(status().isOk());

    ArgumentCaptor<SupportPolicy> captor = ArgumentCaptor.forClass(SupportPolicy.class);
    verify(service).execute(eq(COHORT), captor.capture(), any(), any(), any());
    SupportPolicy captured = captor.getValue();
    assertThat(captured.minScore()).isEqualTo(0.5);
    assertThat(captured.topK()).isEqualTo(8);
    assertThat(captured.minChunks()).isEqualTo(1);
  }

  @Test
  void postRunWithoutAPolicyUsesTheCurrentOne() throws Exception {
    when(service.execute(eq(COHORT), any(), any(), any(), any())).thenReturn(run(true));

    mvc.perform(
            post(URL + "/runs")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"course_cohort_id\":\"" + COHORT + "\"}"))
        .andExpect(status().isOk());

    verify(service).execute(eq(COHORT), isNull(), any(), any(), any());
  }

  @Test
  void postRunForwardsTheIdempotencyKey() throws Exception {
    when(service.execute(eq(COHORT), any(), any(), eq("run-42"), any())).thenReturn(run(true));

    mvc.perform(
            post(URL + "/runs")
                .header("Idempotency-Key", "run-42")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"course_cohort_id\":\"" + COHORT + "\"}"))
        .andExpect(status().isOk());

    verify(service).execute(eq(COHORT), any(), any(), eq("run-42"), any());
  }

  @Test
  void postRunWithAnOutOfRangePolicyIsUnprocessable() throws Exception {
    mvc.perform(
            post(URL + "/runs")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"course_cohort_id\":\"" + COHORT + "\",\"min_score\":1.5}"))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
        .andExpect(jsonPath("$.errors[0].field").value("min_score"));
  }

  @Test
  void postRunWhenEmbeddingsFailIsServiceUnavailable() throws Exception {
    when(service.execute(eq(COHORT), any(), any(), any(), any()))
        .thenThrow(
            new RagBenchmarkService.BenchmarkEmbeddingException(
                "El servicio de embeddings no está disponible", new RuntimeException("boom")));

    mvc.perform(
            post(URL + "/runs")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"course_cohort_id\":\"" + COHORT + "\"}"))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.error").value("embedding_unavailable"));
  }

  @Test
  void postRunWithoutTheCohortIsAValidationError() throws Exception {
    mvc.perform(post(URL + "/runs").contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("validation_error"));
  }

  @Test
  void postRunWithTopKButWithoutMinScoreIsAValidationError() throws Exception {
    mvc.perform(
            post(URL + "/runs")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"course_cohort_id\":\"" + COHORT + "\",\"top_k\":4}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("validation_error"));
  }

  @Test
  void postRunWithMinChunksButWithoutMinScoreIsAValidationError() throws Exception {
    mvc.perform(
            post(URL + "/runs")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"course_cohort_id\":\"" + COHORT + "\",\"min_chunks\":2}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("validation_error"));
  }

  @Test
  void postRunWithoutCasesIsAProblemWithItsOwnCode() throws Exception {
    when(service.execute(eq(COHORT), any(), any(), any(), any()))
        .thenThrow(new RagBenchmarkService.NoBenchmarkCasesException("sin casos"));
    mvc.perform(
            post(URL + "/runs")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"course_cohort_id\":\"" + COHORT + "\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("no_benchmark_cases"));
  }

  @Test
  void postRunWithoutActiveDocumentsIsAProblemWithItsOwnCode() throws Exception {
    when(service.execute(eq(COHORT), any(), any(), any(), any()))
        .thenThrow(new RagBenchmarkService.NoActiveDocumentsException("sin documentos"));
    mvc.perform(
            post(URL + "/runs")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"course_cohort_id\":\"" + COHORT + "\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("no_active_documents"));
  }

  @Test
  void getRunReturnsTheStoredRun() throws Exception {
    RagBenchmarkRun stored = run(true);
    when(service.find(stored.id())).thenReturn(stored);
    mvc.perform(get(URL + "/runs/" + stored.id()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.run_id").value(stored.id().toString()));
  }

  @Test
  void getUnknownRunIsNotFound() throws Exception {
    UUID missing = UUID.randomUUID();
    when(service.find(missing)).thenThrow(new ResourceNotFoundException("no existe"));
    mvc.perform(get(URL + "/runs/" + missing))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.error").value("not_found"));
  }

  @Test
  void postCaseReturnsCreated() throws Exception {
    RagBenchmarkCase item =
        new RagBenchmarkCase(
            UUID.randomUUID(), COHORT, "consulta", UUID.randomUUID(), null, 2, false, true);
    when(service.createCase(any())).thenReturn(item);
    mvc.perform(
            post(URL + "/cases")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"course_cohort_id\":\""
                        + COHORT
                        + "\",\"query_text\":\"consulta\",\"expected_document_id\":\""
                        + item.expectedDocumentId()
                        + "\",\"expected_page_number\":2}"))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.case_id").value(item.id().toString()))
        .andExpect(jsonPath("$.expect_abstention").value(false));
  }

  @Test
  void postAbstentionCaseWithoutDocumentIsCreated() throws Exception {
    RagBenchmarkCase item =
        new RagBenchmarkCase(UUID.randomUUID(), COHORT, "capciosa", null, null, null, true, true);
    when(service.createCase(any())).thenReturn(item);
    mvc.perform(
            post(URL + "/cases")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"course_cohort_id\":\""
                        + COHORT
                        + "\",\"query_text\":\"capciosa\",\"expect_abstention\":true}"))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.expect_abstention").value(true));
  }

  @Test
  void postAnswerCaseWithoutSourceIsAValidationError() throws Exception {
    mvc.perform(
            post(URL + "/cases")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"course_cohort_id\":\"" + COHORT + "\",\"query_text\":\"consulta\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("validation_error"));
  }

  @Test
  void postCaseWithAnOverlongQueryTextIsAValidationError() throws Exception {
    String longQuery = "q".repeat(501);
    mvc.perform(
            post(URL + "/cases")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"course_cohort_id\":\""
                        + COHORT
                        + "\",\"query_text\":\""
                        + longQuery
                        + "\",\"expect_abstention\":true}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("validation_error"));
  }
}
