package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.GenerationDraftStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GenerationDraftStore.DraftApproval;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ReviewEvent;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.Difficulty;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DraftStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratorFixtures;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ModelUsage;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionAnswer;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionType;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewAction;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewedQuestion;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.SourceFragment;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * EP-11·H03 / A2: pruebas de integración para el almacenamiento JDBC de borradores,
 * preguntas y eventos de auditoría de revisión.
 */
class JdbcGenerationDraftStoreIT extends AbstractGenerationIT {

  @Autowired
  private GenerationDraftStore draftStore;

  @Autowired
  private ar.edu.utn.frc.tup.piv.llm.application.port.out.GenerationRequestStore requestStore;

  private UUID insertReadyRequest(UUID requestId) {
    jdbc.update(
        """
        insert into llm.generation_requests (
          id, course_cohort_id, requested_by, kind, status, total_questions,
          type_percent, difficulty_percent, documents, seed, idempotency_key,
          request_hash, attempts, finished_at
        ) values (
          ?, ?, ?, 'THEORY', 'READY', 2,
          '{"MULTIPLE_CHOICE": 100}'::jsonb, '{"EASY": 100}'::jsonb,
          '[{"document_id": "11111111-1111-1111-1111-111111111111"}]'::jsonb,
          12345, ?, ?, 1, now()
        )
        """,
        requestId,
        COHORT,
        TEACHER,
        UUID.randomUUID(),
        UUID.randomUUID().toString().replace("-", ""));
    return requestId;
  }

  @Test
  @DisplayName("saveInitialDraftIfAbsent guarda versión 1 e inserta preguntas de distintos tipos")
  void savesInitialDraftWithDifferentQuestionTypes() {
    UUID reqId = insertReadyRequest(UUID.randomUUID());
    UUID docId = UUID.randomUUID();

    SourceFragment src1 = GeneratorFixtures.fragment(docId, "doc1.pdf", 1, 0, "Texto 1");
    SourceFragment src2 = GeneratorFixtures.fragment(docId, "doc1.pdf", 2, 1, "Texto 2");
    SourceFragment src3 = GeneratorFixtures.fragment(docId, "doc1.pdf", 3, 2, "Texto 3");
    SourceFragment src4 = GeneratorFixtures.fragment(docId, "doc1.pdf", 4, 3, "Texto 4");

    ReviewedQuestion q1 =
        new ReviewedQuestion(
            UUID.randomUUID(),
            1,
            QuestionType.MULTIPLE_CHOICE,
            Difficulty.EASY,
            "¿Cuál es A?",
            new QuestionAnswer.Choice(List.of("A", "B", "C"), 0),
            ReviewStatus.PENDING,
            false,
            0,
            List.of(),
            src1);

    ReviewedQuestion q2 =
        new ReviewedQuestion(
            UUID.randomUUID(),
            2,
            QuestionType.TRUE_FALSE,
            Difficulty.MEDIUM,
            "¿Es verdadero?",
            new QuestionAnswer.TrueFalse(true),
            ReviewStatus.PENDING,
            false,
            0,
            List.of(),
            src2);

    ReviewedQuestion q3 =
        new ReviewedQuestion(
            UUID.randomUUID(),
            3,
            QuestionType.SHORT_ANSWER,
            Difficulty.HARD,
            "Palabra clave",
            new QuestionAnswer.SingleWord("Polimorfismo"),
            ReviewStatus.PENDING,
            false,
            0,
            List.of(),
            src3);

    ReviewedQuestion q4 =
        new ReviewedQuestion(
            UUID.randomUUID(),
            4,
            QuestionType.OPEN_ANSWER,
            Difficulty.HARD,
            "Explique encapsulamiento",
            new QuestionAnswer.Essay("Respuesta esperada sobre encapsulamiento"),
            ReviewStatus.PENDING,
            false,
            0,
            List.of(),
            src4);

    ModelUsage usage = new ModelUsage("groq", "llama-3.3-70b", "v1", 100L, 50L, 2);
    ReviewDraft draft =
        ReviewDraft.initial(
            UUID.randomUUID(),
            reqId,
            COHORT,
            TEACHER,
            usage,
            List.of(q1, q2, q3, q4),
            Instant.now());

    ReviewDraft saved = draftStore.saveInitialDraftIfAbsent(draft);
    assertThat(saved.id()).isEqualTo(draft.id());
    assertThat(saved.version()).isEqualTo(1);
    assertThat(saved.status()).isEqualTo(DraftStatus.IN_REVIEW);
    assertThat(saved.questions()).hasSize(4);

    // Verificar idempotencia: intentar guardar otro borrador para el mismo reqId devuelve el existente
    ReviewDraft duplicate =
        ReviewDraft.initial(
            UUID.randomUUID(),
            reqId,
            COHORT,
            TEACHER,
            usage,
            List.of(q1),
            Instant.now());
    ReviewDraft existing = draftStore.saveInitialDraftIfAbsent(duplicate);
    assertThat(existing.id()).isEqualTo(saved.id());
  }

  @Test
  @DisplayName("una pregunta guardada con ESSAY se lee como OPEN_ANSWER")
  void readsALegacyEssayQuestionAsOpenAnswer() {
    UUID reqId = insertReadyRequest(UUID.randomUUID());
    SourceFragment src = GeneratorFixtures.fragment(UUID.randomUUID(), "doc1.pdf", 1, 0, "Texto");
    ReviewedQuestion essay =
        new ReviewedQuestion(
            UUID.randomUUID(),
            1,
            QuestionType.OPEN_ANSWER,
            Difficulty.HARD,
            "Explique encapsulamiento",
            new QuestionAnswer.Essay("Respuesta esperada"),
            ReviewStatus.PENDING,
            false,
            0,
            List.of(),
            src);
    ReviewDraft draft =
        ReviewDraft.initial(
            UUID.randomUUID(),
            reqId,
            COHORT,
            TEACHER,
            new ModelUsage("groq", "llama-3.3-70b", "v1", 100L, 50L, 2),
            List.of(essay),
            Instant.now());
    draftStore.saveInitialDraftIfAbsent(draft);
    // La fila queda como la escribía la versión anterior al renombre.
    jdbc.update(
        "update llm.generation_draft_questions set question_type = 'ESSAY' where draft_id = ?",
        draft.id());

    ReviewDraft found = draftStore.findLatest(COHORT, reqId).orElseThrow();

    assertThat(found.questions()).singleElement().extracting(ReviewedQuestion::type)
        .isEqualTo(QuestionType.OPEN_ANSWER);
  }

  @Test
  @DisplayName("emparejar, ordenar y completar se guardan y se leen sin perder la estructura")
  void savesAndReadsTheStructuredQuestionTypes() {
    UUID reqId = insertReadyRequest(UUID.randomUUID());
    SourceFragment src = GeneratorFixtures.fragment(UUID.randomUUID(), "doc1.pdf", 1, 0, "Texto");
    QuestionAnswer matching =
        new QuestionAnswer.Matching(
            List.of(new QuestionAnswer.Pair("Pila", "LIFO"), new QuestionAnswer.Pair("Cola", "FIFO")));
    QuestionAnswer ordering = new QuestionAnswer.Ordering(List.of("Calcular", "Ubicar", "Agregar"));
    QuestionAnswer missing =
        new QuestionAnswer.MissingWord(
            "Una pila apila y ___ elementos.",
            List.of(new QuestionAnswer.Gap(List.of("desapila", "encola", "ordena"), 0)));
    List<ReviewedQuestion> questions =
        List.of(
            structured(1, matching, src), structured(2, ordering, src), structured(3, missing, src));
    draftStore.saveInitialDraftIfAbsent(
        ReviewDraft.initial(
            UUID.randomUUID(),
            reqId,
            COHORT,
            TEACHER,
            new ModelUsage("groq", "llama-3.3-70b", "v1", 100L, 50L, 2),
            questions,
            Instant.now()));

    ReviewDraft found = draftStore.findLatest(COHORT, reqId).orElseThrow();

    assertThat(found.questions())
        .extracting(ReviewedQuestion::type)
        .containsExactly(QuestionType.MATCHING, QuestionType.ORDERING, QuestionType.MISSING_WORD);
    assertThat(found.questions())
        .extracting(ReviewedQuestion::answer)
        .containsExactly(matching, ordering, missing);
  }

  @Test
  @DisplayName("numérica y Cloze se guardan y se leen con sus números y sus huecos")
  void savesAndReadsNumericAndClozeQuestions() {
    UUID reqId = insertReadyRequest(UUID.randomUUID());
    SourceFragment src = GeneratorFixtures.fragment(UUID.randomUUID(), "doc1.pdf", 1, 0, "Texto");
    QuestionAnswer numeric = new QuestionAnswer.Numeric(new BigDecimal("443"), new BigDecimal("0.5"));
    QuestionAnswer cloze =
        new QuestionAnswer.Cloze(
            "Se ___ al superar ___; usa ___.",
            List.of(
                new QuestionAnswer.Blank(BigDecimal.ONE, new QuestionAnswer.SingleWord("redimensiona")),
                new QuestionAnswer.Blank(
                    new BigDecimal("2.5"), new QuestionAnswer.Numeric(new BigDecimal("0.75"), BigDecimal.ZERO)),
                new QuestionAnswer.Blank(
                    BigDecimal.ONE, new QuestionAnswer.Choice(List.of("a", "b", "c", "d"), 2))));
    draftStore.saveInitialDraftIfAbsent(
        ReviewDraft.initial(
            UUID.randomUUID(),
            reqId,
            COHORT,
            TEACHER,
            new ModelUsage("groq", "llama-3.3-70b", "v1", 100L, 50L, 2),
            List.of(structured(1, numeric, src), structured(2, cloze, src)),
            Instant.now()));

    ReviewDraft found = draftStore.findLatest(COHORT, reqId).orElseThrow();

    assertThat(found.questions())
        .extracting(ReviewedQuestion::type)
        .containsExactly(QuestionType.NUMERIC, QuestionType.CLOZE);
    assertThat(found.questions()).extracting(ReviewedQuestion::answer).containsExactly(numeric, cloze);
  }

  @Test
  @DisplayName("una respuesta de completar guardada sin el índice correcto falla en vez de asumir la opción 0")
  void anIncompleteStructuredAnswerFailsInsteadOfDefaulting() {
    UUID reqId = insertReadyRequest(UUID.randomUUID());
    SourceFragment src = GeneratorFixtures.fragment(UUID.randomUUID(), "doc1.pdf", 1, 0, "Texto");
    QuestionAnswer missing =
        new QuestionAnswer.MissingWord(
            "Una pila apila y ___.", List.of(new QuestionAnswer.Gap(List.of("desapila", "encola"), 0)));
    ReviewDraft draft =
        ReviewDraft.initial(
            UUID.randomUUID(),
            reqId,
            COHORT,
            TEACHER,
            new ModelUsage("groq", "llama-3.3-70b", "v1", 100L, 50L, 2),
            List.of(structured(1, missing, src)),
            Instant.now());
    draftStore.saveInitialDraftIfAbsent(draft);
    jdbc.update(
        "update llm.generation_draft_questions set answer = cast(? as jsonb) where draft_id = ?",
        "{\"text\":\"Una pila apila y ___.\",\"gaps\":[{\"options\":[\"desapila\",\"encola\"]}]}",
        draft.id());

    // El @Repository traduce la falla a una excepción de acceso a datos de Spring.
    assertThatThrownBy(() -> draftStore.findLatest(COHORT, reqId))
        .hasRootCauseInstanceOf(IllegalStateException.class)
        .hasMessageContaining("correct_index");
  }

  private static ReviewedQuestion structured(int position, QuestionAnswer answer, SourceFragment src) {
    return new ReviewedQuestion(
        UUID.randomUUID(),
        position,
        answer.type(),
        Difficulty.MEDIUM,
        "Consigna " + position,
        answer,
        ReviewStatus.PENDING,
        false,
        0,
        List.of(),
        src);
  }

  @Test
  @DisplayName("regenerationContext de un pedido por porcentajes no trae distribución")
  void aRequestByPercentsHasNoDistributionInItsContext() {
    UUID request = insertReadyRequest(UUID.randomUUID());

    assertThat(draftStore.regenerationContext(COHORT, request).orElseThrow().distribution())
        .isEmpty();
  }

  @Test
  @DisplayName("regenerationContext devuelve el tema y las indicaciones del pedido, por cohorte")
  void readsTheRegenerationContextOfTheRequest() {
    UUID reqId = insertReadyRequest(UUID.randomUUID());
    jdbc.update(
        "update llm.generation_requests set focus_topic = ?, instructions = ? where id = ?",
        "recursividad",
        "sin código",
        reqId);

    var context = draftStore.regenerationContext(COHORT, reqId).orElseThrow();

    assertThat(context.focusTopic()).isEqualTo("recursividad");
    assertThat(context.instructions()).isEqualTo("sin código");
    assertThat(draftStore.regenerationContext(UUID.randomUUID(), reqId)).isEmpty();
    assertThat(draftStore.regenerationContext(COHORT, UUID.randomUUID())).isEmpty();
  }

  @Test
  @DisplayName("findLatest y findByVersion respetan aislamiento por cohorte y devuelven preguntas ordenadas")
  void findsDraftWithCohortIsolation() {
    UUID reqId = insertReadyRequest(UUID.randomUUID());
    SourceFragment src = GeneratorFixtures.fragment(UUID.randomUUID(), "doc.pdf", 1, 0);
    ReviewedQuestion q1 = GeneratorFixtures.reviewedQuestion(1, ReviewStatus.PENDING, src);
    ReviewedQuestion q2 = GeneratorFixtures.reviewedQuestion(2, ReviewStatus.PENDING, src);

    ReviewDraft draft = GeneratorFixtures.reviewDraft(reqId, COHORT, TEACHER, List.of(q2, q1));
    draftStore.saveInitialDraftIfAbsent(draft);

    // Consulta con cohorte correcta
    Optional<ReviewDraft> found = draftStore.findLatest(COHORT, reqId);
    assertThat(found).isPresent();
    assertThat(found.get().questions()).hasSize(2);
    assertThat(found.get().questions().get(0).position()).isEqualTo(1);
    assertThat(found.get().questions().get(1).position()).isEqualTo(2);

    // Consulta por versión específica
    Optional<ReviewDraft> byVersion = draftStore.findByVersion(COHORT, reqId, 1);
    assertThat(byVersion).isPresent();
    assertThat(byVersion.get().id()).isEqualTo(draft.id());

    // Cohorte distinta no encuentra el borrador (aislamiento)
    UUID otherCohort = UUID.randomUUID();
    assertThat(draftStore.findLatest(otherCohort, reqId)).isEmpty();
    assertThat(draftStore.findByVersion(otherCohort, reqId, 1)).isEmpty();
    assertThat(draftStore.findByVersion(COHORT, reqId, 99)).isEmpty();
  }

  @Test
  @DisplayName("lockForUpdate y lockLatestForUpdate obtienen el borrador con sus preguntas")
  void locksDraftsForUpdate() {
    UUID reqId = insertReadyRequest(UUID.randomUUID());
    SourceFragment src = GeneratorFixtures.fragment(UUID.randomUUID(), "doc.pdf", 1, 0);
    ReviewedQuestion q = GeneratorFixtures.reviewedQuestion(1, ReviewStatus.PENDING, src);
    ReviewDraft draft = GeneratorFixtures.reviewDraft(reqId, COHORT, TEACHER, List.of(q));
    draftStore.saveInitialDraftIfAbsent(draft);

    Optional<ReviewDraft> lockedById = draftStore.lockForUpdate(COHORT, draft.id());
    assertThat(lockedById).isPresent();
    assertThat(lockedById.get().questions()).hasSize(1);

    Optional<ReviewDraft> lockedLatest = draftStore.lockLatestForUpdate(COHORT, reqId);
    assertThat(lockedLatest).isPresent();
    assertThat(lockedLatest.get().id()).isEqualTo(draft.id());

    // Con ID inexistente
    assertThat(draftStore.lockForUpdate(COHORT, UUID.randomUUID())).isEmpty();
    assertThat(draftStore.lockLatestForUpdate(UUID.randomUUID(), reqId)).isEmpty();
  }

  @Test
  @DisplayName("updateQuestion actualiza enunciado, respuesta, estado, regeneraciones y motivos")
  void updatesQuestionSuccessfully() {
    UUID reqId = insertReadyRequest(UUID.randomUUID());
    SourceFragment src = GeneratorFixtures.fragment(UUID.randomUUID(), "doc.pdf", 1, 0);
    ReviewedQuestion q = GeneratorFixtures.reviewedQuestion(1, ReviewStatus.PENDING, src);
    ReviewDraft draft = GeneratorFixtures.reviewDraft(reqId, COHORT, TEACHER, List.of(q));
    draftStore.saveInitialDraftIfAbsent(draft);

    ReviewedQuestion updatedQ =
        new ReviewedQuestion(
            q.id(),
            q.position(),
            q.type(),
            q.difficulty(),
            "Enunciado editado por docente",
            new QuestionAnswer.Choice(List.of("Opción X", "Opción Y"), 1),
            ReviewStatus.APPROVED,
            true,
            1,
            List.of("Motivo corregido"),
            src);

    boolean ok = draftStore.updateQuestion(COHORT, draft.id(), updatedQ);
    assertThat(ok).isTrue();

    ReviewDraft reloaded = draftStore.findByVersion(COHORT, reqId, 1).orElseThrow();
    ReviewedQuestion loadedQ = reloaded.questions().get(0);
    assertThat(loadedQ.statement()).isEqualTo("Enunciado editado por docente");
    assertThat(loadedQ.reviewStatus()).isEqualTo(ReviewStatus.APPROVED);
    assertThat(loadedQ.edited()).isTrue();
    assertThat(loadedQ.regenerationsUsed()).isEqualTo(1);
    assertThat(loadedQ.failureReasons()).containsExactly("Motivo corregido");

    // Con cohorte o ID incorrecto devuelve false
    boolean fail = draftStore.updateQuestion(UUID.randomUUID(), draft.id(), updatedQ);
    assertThat(fail).isFalse();
  }

  @Test
  @DisplayName("markApproved cambia el estado a APPROVED e impide re-aprobación")
  void marksApprovedAndPreventsDoubleApproval() {
    UUID reqId = insertReadyRequest(UUID.randomUUID());
    SourceFragment src = GeneratorFixtures.fragment(UUID.randomUUID(), "doc.pdf", 1, 0);
    ReviewedQuestion q = GeneratorFixtures.reviewedQuestion(1, ReviewStatus.APPROVED, src);
    ReviewDraft draft = GeneratorFixtures.reviewDraft(reqId, COHORT, TEACHER, List.of(q));
    draftStore.saveInitialDraftIfAbsent(draft);

    Instant approvedAt = Instant.now();
    DraftApproval approval = new DraftApproval(TEACHER, approvedAt, 1, 0);

    boolean approved = draftStore.markApproved(COHORT, draft.id(), approval);
    assertThat(approved).isTrue();

    ReviewDraft reloaded = draftStore.findByVersion(COHORT, reqId, 1).orElseThrow();
    assertThat(reloaded.status()).isEqualTo(DraftStatus.APPROVED);
    assertThat(reloaded.approvedBy()).isEqualTo(TEACHER);
    assertThat(reloaded.approvedAt()).isNotNull();

    // Re-aprobar devuelve false porque ya no está IN_REVIEW
    boolean doubleApproved = draftStore.markApproved(COHORT, draft.id(), approval);
    assertThat(doubleApproved).isFalse();
  }

  @Test
  @DisplayName("draftSummaries resume la última versión de cada pedido y omite los que no tienen")
  void summarizesTheLastVersionOfEachRequest() {
    UUID approved = insertReadyRequest(UUID.randomUUID());
    UUID withoutDraft = insertReadyRequest(UUID.randomUUID());
    SourceFragment src = GeneratorFixtures.fragment(UUID.randomUUID(), "doc.pdf", 1, 0);
    ReviewDraft firstVersion =
        GeneratorFixtures.reviewDraft(
            approved,
            COHORT,
            TEACHER,
            List.of(
                GeneratorFixtures.reviewedQuestion(1, ReviewStatus.APPROVED, src),
                GeneratorFixtures.reviewedQuestion(2, ReviewStatus.DISCARDED, src)));
    draftStore.saveInitialDraftIfAbsent(firstVersion);
    draftStore.markApproved(
        COHORT, firstVersion.id(), new DraftApproval(TEACHER, Instant.now(), 1, 1));

    var summaries = requestStore.draftSummaries(COHORT, List.of(approved, withoutDraft));

    assertThat(summaries).containsOnlyKeys(approved);
    assertThat(summaries.get(approved).version()).isEqualTo(1);
    assertThat(summaries.get(approved).status().name()).isEqualTo("APPROVED");
    assertThat(summaries.get(approved).approved()).isEqualTo(1);
    assertThat(summaries.get(approved).discarded()).isEqualTo(1);

    draftStore.createNextVersion(
        draftStore
            .findByVersion(COHORT, approved, 1)
            .orElseThrow()
            .createNextVersion(UUID.randomUUID(), TEACHER, Instant.now()));

    var afterNewVersion = requestStore.draftSummaries(COHORT, List.of(approved));
    assertThat(afterNewVersion.get(approved).version()).isEqualTo(2);
    assertThat(afterNewVersion.get(approved).status().name()).isEqualTo("IN_REVIEW");
  }

  @Test
  @DisplayName("draftSummaries no devuelve borradores de otro curso ni consulta sin pedidos")
  void keepsTheSummariesInsideTheCourse() {
    UUID request = insertReadyRequest(UUID.randomUUID());
    SourceFragment src = GeneratorFixtures.fragment(UUID.randomUUID(), "doc.pdf", 1, 0);
    draftStore.saveInitialDraftIfAbsent(
        GeneratorFixtures.reviewDraft(
            request,
            COHORT,
            TEACHER,
            List.of(GeneratorFixtures.reviewedQuestion(1, ReviewStatus.PENDING, src))));

    assertThat(requestStore.draftSummaries(UUID.randomUUID(), List.of(request))).isEmpty();
    assertThat(requestStore.draftSummaries(COHORT, List.of())).isEmpty();
  }

  @Test
  @DisplayName("createNextVersion persiste la nueva versión y mantiene la anterior intacta")
  void createsNextVersionPreservingPrevious() {
    UUID reqId = insertReadyRequest(UUID.randomUUID());
    SourceFragment src = GeneratorFixtures.fragment(UUID.randomUUID(), "doc.pdf", 1, 0);
    ReviewedQuestion q1 = GeneratorFixtures.reviewedQuestion(1, ReviewStatus.APPROVED, src);
    ReviewDraft draftV1 = GeneratorFixtures.reviewDraft(reqId, COHORT, TEACHER, List.of(q1));
    draftStore.saveInitialDraftIfAbsent(draftV1);

    // Aprobamos la V1
    draftStore.markApproved(COHORT, draftV1.id(), new DraftApproval(TEACHER, Instant.now(), 1, 0));
    ReviewDraft approvedV1 = draftStore.findByVersion(COHORT, reqId, 1).orElseThrow();

    // Creamos V2 basada en V1
    ReviewDraft draftV2 =
        approvedV1.createNextVersion(UUID.randomUUID(), TEACHER, Instant.now());

    ReviewDraft savedV2 = draftStore.createNextVersion(draftV2);
    assertThat(savedV2.version()).isEqualTo(2);
    assertThat(savedV2.basedOnVersion()).isEqualTo(1);
    assertThat(savedV2.status()).isEqualTo(DraftStatus.IN_REVIEW);

    // findLatest ahora devuelve V2
    ReviewDraft latest = draftStore.findLatest(COHORT, reqId).orElseThrow();
    assertThat(latest.version()).isEqualTo(2);

    // V1 sigue en APPROVED
    ReviewDraft v1 = draftStore.findByVersion(COHORT, reqId, 1).orElseThrow();
    assertThat(v1.status()).isEqualTo(DraftStatus.APPROVED);
  }

  @Test
  @DisplayName("recordReviewEvent persiste eventos de auditoría")
  void recordsReviewAuditEvents() {
    UUID reqId = insertReadyRequest(UUID.randomUUID());
    SourceFragment src = GeneratorFixtures.fragment(UUID.randomUUID(), "doc.pdf", 1, 0);
    ReviewedQuestion q = GeneratorFixtures.reviewedQuestion(1, ReviewStatus.PENDING, src);
    ReviewDraft draft = GeneratorFixtures.reviewDraft(reqId, COHORT, TEACHER, List.of(q));
    draftStore.saveInitialDraftIfAbsent(draft);

    ReviewEvent event =
        new ReviewEvent(
            UUID.randomUUID(),
            draft.id(),
            q.id(),
            COHORT,
            TEACHER,
            ReviewAction.EDITED,
            "{\"statement\":\"original\"}",
            "{\"statement\":\"modificado\"}",
            "req-123",
            "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
            Instant.now());

    draftStore.recordReviewEvent(event);

    Integer count =
        jdbc.queryForObject(
            """
            select count(*) from llm.generation_review_events
            where draft_id = ? and question_id = ? and action = 'EDITED'
            """,
            Integer.class,
            draft.id(),
            q.id());
    assertThat(count).isEqualTo(1);
  }
}
