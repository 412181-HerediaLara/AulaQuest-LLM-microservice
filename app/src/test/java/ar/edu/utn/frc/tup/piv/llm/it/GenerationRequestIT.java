package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.generator.SampleCourseMaterial;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DocumentRange;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.InsufficientMaterialException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Pedido de generación y su estado de punta a punta contra PostgreSQL real: aceptación sin esperar,
 * idempotencia, validación, estados, reintentos sin duplicar y claim concurrente con SKIP LOCKED.
 * El cupo diario se sube para poder hacer varios pedidos; su comportamiento está en
 * {@link GenerationDailyQuotaIT}.
 */
@TestPropertySource(properties = "llm.generator.jobs.daily-quota=100")
class GenerationRequestIT extends AbstractGenerationIT {

  private static final int MAX_ATTEMPTS = 3;

  @Test
  void aValidRequestIsAcceptedAsPendingAndAdvancesToReady() throws Exception {
    MvcResult result = mvc.perform(create(validBody(), UUID.randomUUID())).andExpect(status().isAccepted())
        .andExpect(jsonPath("$.status").value("PENDING"))
        .andExpect(jsonPath("$.kind").value("THEORY"))
        .andExpect(jsonPath("$.total_questions").value(10))
        .andReturn();
    String id = json.readTree(result.getResponse().getContentAsString()).get("id").asText();
    assertThat(result.getResponse().getHeader("Location")).isEqualTo(BASE + "/" + id);
    assertThat(statusOf(id)).isEqualTo("PENDING");
    assertThat(producer.produced()).isEmpty();

    assertThat(runner.runNext()).isTrue();

    mvc.perform(asTeacher(get(BASE + "/" + id), COHORT))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("READY"))
        .andExpect(jsonPath("$.attempts").value(1))
        .andExpect(jsonPath("$.finished_at").exists())
        .andExpect(jsonPath("$.failure_code").doesNotExist());
    assertThat(runner.runNext()).isFalse();
    assertThat(producer.produced()).hasSize(1);
  }

  @Test
  void theWorkerReceivesTheRequestExactlyAsItWasAskedWithItsTrace() throws Exception {
    accept(UUID.randomUUID());

    runner.runNext();

    GenerationRequest received = producer.produced().get(0);
    assertThat(received.courseCohortId()).isEqualTo(COHORT);
    assertThat(received.requestedBy()).isEqualTo(TEACHER);
    assertThat(received.spec().plan().total()).isEqualTo(10);
    assertThat(received.spec().plan().typePercent()).hasSize(3);
    assertThat(received.spec().plan().difficultyPercent()).hasSize(1);
    assertThat(received.spec().scope().documents()).hasSize(2);
    assertThat(received.spec().scope().focusTopic()).isEqualTo("listas");
    assertThat(received.spec().instructions()).isEqualTo("Preguntas cortas");
    assertThat(received.trace().requestId()).isEqualTo("req-it-1");
    assertThat(received.trace().traceparent()).startsWith("00-0af765");
  }

  @Test
  void theDocumentsAreStoredWithSnakeCaseKeysAndReadBackUnchanged() throws Exception {
    String ranged =
        validBody()
            .replace(
                "{\"document_id\":\"" + SampleCourseMaterial.NOTES.id() + "\"}",
                "{\"document_id\":\"" + SampleCourseMaterial.NOTES.id() + "\",\"page_from\":2,\"page_to\":3}");
    mvc.perform(create(ranged, UUID.randomUUID())).andExpect(status().isAccepted());

    String stored = jdbc.queryForObject("select documents::text from llm.generation_requests", String.class);
    assertThat(stored)
        .contains("\"document_id\"", "\"page_from\": 2", "\"page_to\": 3")
        .doesNotContain("documentId", "pageFrom", "pageTo");

    runner.runNext();

    assertThat(producer.produced().get(0).spec().scope().documents())
        .containsExactly(
            new DocumentRange(SampleCourseMaterial.NOTES.id(), 2, 3),
            new DocumentRange(SampleCourseMaterial.GUIDE.id(), null, null));
  }

  @Test
  void theSameKeyReturnsTheSameRequestAndCreatesNoOther() throws Exception {
    UUID key = UUID.randomUUID();
    String first = accept(key);

    mvc.perform(create(validBody(), key))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(first));

    assertThat(rows()).isEqualTo(1);
  }

  @Test
  void theSameKeyWithAnotherRequestIsRejectedAndCreatesNothing() throws Exception {
    UUID key = UUID.randomUUID();
    accept(key);

    mvc.perform(create(requestBody(SampleCourseMaterial.NOTES.id()), key))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.error").value("idempotency_key_reused"));

    assertThat(rows()).isEqualTo(1);
  }

  @Test
  void aReplayStillWorksAfterTheDocumentWasRetired() throws Exception {
    UUID key = UUID.randomUUID();
    String first = accept(key);
    material.retire(SampleCourseMaterial.GUIDE.id());

    try {
      mvc.perform(create(validBody(), key)).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(first));
    } finally {
      material.addDocument(COHORT, SampleCourseMaterial.GUIDE);
    }
  }

  @Test
  void anInvalidRequestAnswers400AndCreatesNothing() throws Exception {
    String notes = SampleCourseMaterial.NOTES.id().toString();
    List<String> invalid =
        List.of(
            validBody().replace("THEORY", "OTHER"),
            validBody().replace("\"total_questions\":10", "\"total_questions\":0"),
            validBody().replace("\"MULTIPLE_CHOICE\":60", "\"MULTIPLE_CHOICE\":50"),
            validBody().replace("\"MEDIUM\":100", "\"MEDIUM\":90"),
            requestBody(SampleCourseMaterial.RETIRED.id()),
            requestBody(SampleCourseMaterial.FOREIGN.id()),
            requestBody(UUID.randomUUID()),
            requestBody(),
            requestBody(UUID.fromString(notes), UUID.fromString(notes)),
            validBody().replace("Preguntas cortas", "x".repeat(1_001)),
            validBody().replace("listas", "y".repeat(201)),
            "{\"kind\":");
    for (String candidate : invalid) {
      mvc.perform(create(candidate, UUID.randomUUID())).andExpect(status().isBadRequest());
    }

    assertThat(rows()).isZero();
  }

  @Test
  void aNullDocumentAnswers400WithTheValidationErrorAndCreatesNothing() throws Exception {
    String notes = SampleCourseMaterial.NOTES.id().toString();
    // Un elemento nulo en documents no debe terminar en 500 por la copia de la lista.
    List<String> withNull =
        List.of(
            validBody().replaceAll("\"documents\":\\[.*?],\"focus", "\"documents\":[null],\"focus"),
            validBody()
                .replaceAll(
                    "\"documents\":\\[.*?],\"focus",
                    "\"documents\":[{\"document_id\":\"" + notes + "\"},null],\"focus"));
    for (String candidate : withNull) {
      mvc.perform(create(candidate, UUID.randomUUID()))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.error").value("validation_error"))
          .andExpect(
              jsonPath("$.violations[0]")
                  .value("El identificador del documento es obligatorio"));
    }

    assertThat(rows()).isZero();
  }

  @Test
  void aPageRangeBeyondTheDocumentAnswers400() throws Exception {
    String beyond =
        validBody()
            .replace(
                "{\"document_id\":\"" + SampleCourseMaterial.NOTES.id() + "\"}",
                "{\"document_id\":\"" + SampleCourseMaterial.NOTES.id() + "\",\"page_from\":1,\"page_to\":99}");

    mvc.perform(create(beyond, UUID.randomUUID()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.violations[0]").value(org.hamcrest.Matchers.containsString("rango de páginas")));
    assertThat(rows()).isZero();
  }

  @Test
  void aMissingIdempotencyKeyAnswers400() throws Exception {
    mvc.perform(
            asTeacher(post(BASE), COHORT).content(validBody()))
        .andExpect(status().isBadRequest());
    assertThat(rows()).isZero();
  }

  @Test
  void whoIsNotATeacherOfTheCourseAnswers403AndNothingIsCreated() throws Exception {
    UUID otherCourse = UUID.randomUUID();
    mvc.perform(
            asTeacher(post("/api/llm/v1/courses/" + COHORT + "/generation-requests"), otherCourse)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .content(validBody()))
        .andExpect(status().isForbidden());
    mvc.perform(asTeacher(get(BASE), otherCourse)).andExpect(status().isForbidden());

    assertThat(rows()).isZero();
  }

  @Test
  void aRequestOfAnotherTeacherLooksLikeItDoesNotExist() throws Exception {
    UUID foreign = UUID.randomUUID();
    jdbc.update(
        "insert into llm.generation_requests (id, course_cohort_id, requested_by, kind, total_questions,"
            + " type_percent, difficulty_percent, documents, seed, idempotency_key, request_hash)"
            + " values (?, ?, ?, 'THEORY', 5, '{}'::jsonb, '{}'::jsonb, '[]'::jsonb, 1, ?, 'h')",
        foreign,
        COHORT,
        UUID.randomUUID(),
        UUID.randomUUID());

    mvc.perform(asTeacher(get(BASE + "/" + foreign), COHORT)).andExpect(status().isNotFound());
    mvc.perform(asTeacher(get(BASE + "/" + UUID.randomUUID()), COHORT)).andExpect(status().isNotFound());
    mvc.perform(asTeacher(get(BASE), COHORT))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(0));
  }

  @Test
  void theListShowsTheTeachersRequestsNewestFirst() throws Exception {
    String older = accept(UUID.randomUUID());
    Thread.sleep(20);
    String newer = accept(UUID.randomUUID());

    mvc.perform(asTeacher(get(BASE), COHORT))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(2))
        .andExpect(jsonPath("$.items[0].id").value(newer))
        .andExpect(jsonPath("$.items[1].id").value(older));
  }

  @Test
  void aFailingGeneratorIsRetriedWithoutDuplicatingAndEndsFailedWithItsReason() throws Exception {
    producer.failure.set(new IllegalStateException("el proveedor no respondió, clave sk-secreta"));
    String id = accept(UUID.randomUUID());

    for (int attempt = 1; attempt < MAX_ATTEMPTS; attempt++) {
      assertThat(runner.runNext()).isTrue();
      assertThat(statusOf(id)).isEqualTo("PENDING");
      assertThat(runner.runNext()).as("la espera del reintento todavía no venció").isFalse();
      makeRetryDue(id);
    }
    assertThat(runner.runNext()).isTrue();

    mvc.perform(asTeacher(get(BASE + "/" + id), COHORT))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("FAILED"))
        .andExpect(jsonPath("$.attempts").value(MAX_ATTEMPTS))
        .andExpect(jsonPath("$.failure_code").value("GENERATION_FAILED"))
        .andExpect(jsonPath("$.failure_detail").value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("sk-secreta"))))
        .andExpect(jsonPath("$.finished_at").exists());
    assertThat(producer.produced()).hasSize(MAX_ATTEMPTS);
    makeRetryDue(id);
    assertThat(runner.runNext()).as("un pedido fallido no se vuelve a tomar").isFalse();
    assertThat(rows()).isEqualTo(1);
  }

  @Test
  void aRequestThatFailsOnceAndThenWorksIsReadyAfterASingleSuccess() throws Exception {
    producer.failure.set(new IllegalStateException("falla pasajera"));
    String id = accept(UUID.randomUUID());
    runner.runNext();
    producer.failure.set(null);
    makeRetryDue(id);

    assertThat(runner.runNext()).isTrue();

    mvc.perform(asTeacher(get(BASE + "/" + id), COHORT))
        .andExpect(jsonPath("$.status").value("READY"))
        .andExpect(jsonPath("$.attempts").value(2))
        .andExpect(jsonPath("$.failure_code").doesNotExist());
    assertThat(runner.runNext()).isFalse();
  }

  @Test
  void insufficientMaterialFailsAtOnceWithoutRetrying() throws Exception {
    producer.failure.set(new InsufficientMaterialException(10, 3));
    String id = accept(UUID.randomUUID());

    runner.runNext();

    mvc.perform(asTeacher(get(BASE + "/" + id), COHORT))
        .andExpect(jsonPath("$.status").value("FAILED"))
        .andExpect(jsonPath("$.attempts").value(1))
        .andExpect(jsonPath("$.failure_code").value("INSUFFICIENT_MATERIAL"))
        .andExpect(jsonPath("$.failure_detail").value(org.hamcrest.Matchers.containsString("necesita 10")));
  }

  @Test
  void twoConcurrentWorkersNeverTakeTheSameRequest() throws Exception {
    for (int i = 0; i < 6; i++) {
      accept(UUID.randomUUID());
    }
    ExecutorService pool = Executors.newFixedThreadPool(4);
    try {
      CountDownLatch start = new CountDownLatch(1);
      List<Future<List<UUID>>> workers = new ArrayList<>();
      for (int w = 0; w < 4; w++) {
        workers.add(
            pool.submit(
                () -> {
                  start.await();
                  List<UUID> taken = new ArrayList<>();
                  while (true) {
                    var claimed = store.claimNext(Duration.ofMinutes(10));
                    if (claimed.isEmpty()) {
                      return taken;
                    }
                    taken.add(claimed.get().id());
                  }
                }));
      }
      start.countDown();
      List<UUID> all = new ArrayList<>();
      for (Future<List<UUID>> worker : workers) {
        all.addAll(worker.get());
      }
      assertThat(all).hasSize(6).doesNotHaveDuplicates();
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void aRunningRequestThatNeverFinishedIsTakenAgainAfterTheMaximumTime() throws Exception {
    String id = accept(UUID.randomUUID());
    store.claimNext(Duration.ofMinutes(10));
    assertThat(statusOf(id)).isEqualTo("GENERATING");
    assertThat(runner.runNext()).as("todavía dentro del tiempo máximo").isFalse();
    jdbc.update("update llm.generation_requests set started_at = now() - interval '11 minutes' where id = ?::uuid", id);

    assertThat(runner.runNext()).isTrue();

    mvc.perform(asTeacher(get(BASE + "/" + id), COHORT))
        .andExpect(jsonPath("$.status").value("READY"))
        .andExpect(jsonPath("$.attempts").value(2));
  }

  @Test
  void aRunningRequestRetakenAfterTheLastAttemptFailsInsteadOfLoopingForever() throws Exception {
    String id = accept(UUID.randomUUID());
    jdbc.update(
        "update llm.generation_requests set status = 'GENERATING', attempts = ?, started_at = now() - interval '11 minutes'"
            + " where id = ?::uuid",
        MAX_ATTEMPTS,
        id);

    assertThat(runner.runNext()).isTrue();

    mvc.perform(asTeacher(get(BASE + "/" + id), COHORT))
        .andExpect(jsonPath("$.status").value("FAILED"))
        .andExpect(jsonPath("$.failure_code").value("ATTEMPTS_EXHAUSTED"));
    assertThat(producer.produced()).isEmpty();
  }

  @Test
  void aTransitionOnARequestThatIsNoLongerGeneratingChangesNothing() throws Exception {
    String id = accept(UUID.randomUUID());
    UUID requestId = UUID.fromString(id);

    assertThat(store.markReady(requestId, 1)).isFalse();
    assertThat(store.retryLater(requestId, 1, Duration.ofSeconds(1), "X")).isFalse();
    assertThat(store.fail(requestId, 1, "X", "detalle")).isFalse();
    assertThat(statusOf(id)).isEqualTo("PENDING");
  }

  @Test
  void aWorkerThatLostTheRequestToAnotherAttemptChangesNothing() throws Exception {
    String id = accept(UUID.randomUUID());
    UUID requestId = UUID.fromString(id);
    jdbc.update(
        "update llm.generation_requests set status = 'GENERATING', attempts = 2, started_at = now()"
            + " where id = ?::uuid",
        id);

    assertThat(store.markReady(requestId, 1)).isFalse();
    assertThat(store.retryLater(requestId, 1, Duration.ofSeconds(1), "X")).isFalse();
    assertThat(store.fail(requestId, 1, "X", "detalle")).isFalse();
    assertThat(statusOf(id)).isEqualTo("GENERATING");
    assertThat(store.markReady(requestId, 2)).isTrue();
  }

  private void makeRetryDue(String id) {
    jdbc.update("update llm.generation_requests set next_attempt_at = now() - interval '1 second' where id = ?::uuid", id);
  }
}
