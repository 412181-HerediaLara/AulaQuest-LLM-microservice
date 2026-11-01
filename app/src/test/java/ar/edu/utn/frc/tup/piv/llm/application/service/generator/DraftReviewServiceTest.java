package ar.edu.utn.frc.tup.piv.llm.application.service.generator;

import static ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratorFixtures.failedReviewedQuestion;
import static ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratorFixtures.fragment;
import static ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratorFixtures.reviewedQuestion;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.generator.InMemoryGeneratorMaterialAdapter;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GenerationDraftStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GeneratorMaterialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.QuestionModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ReviewEvent;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.Difficulty;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DraftNotEditableException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DraftNotReadyException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DraftStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DraftVersionInReviewException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratorLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationRequestValidator;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.InvalidGenerationRequestException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.InvalidQuestionException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.MaterialDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ModelUsage;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.PendingQuestionsException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionAnswer;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.RegenerationLimitReachedException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.RetiredSourcesException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewAction;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewedQuestion;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.SourceFragment;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionOperations;

/** Editar, descartar y regenerar una pregunta del borrador sin tocar las demás. */
class DraftReviewServiceTest {

  private static final GeneratorLimits LIMITS = GeneratorLimits.defaults();
  private static final GenerationRequestValidator VALIDATOR = new GenerationRequestValidator(LIMITS);
  private static final String LONG_STATEMENT = "¿Cuál es la función primordial de la clave primaria?";
  private static final Instant NOW = Instant.parse("2026-10-03T12:00:00Z");

  private final GenerationDraftStore store = mock(GenerationDraftStore.class);
  @SuppressWarnings("unchecked")
  private final ObjectProvider<QuestionGenerationService> provider =
      mock(ObjectProvider.class);
  @SuppressWarnings("unchecked")
  private final ObjectProvider<GeneratorMaterialPort> material = mock(ObjectProvider.class);
  private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
  private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
  private final GeneratorReviewMetrics metrics = new GeneratorReviewMetrics(registry);

  private final UUID cohort = UUID.randomUUID();
  private final UUID requestId = UUID.randomUUID();
  private final UUID teacher = UUID.randomUUID();
  private final CallerIdentity actor =
      new CallerIdentity(
          "admin-service", teacher, "req-1", "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01");

  private DraftReviewService service;

  @BeforeEach
  void setUp() {
    service =
        new DraftReviewService(
            store,
            new QuestionJsonReader(new ObjectMapper(), LIMITS),
            provider,
            material,
            clock,
            metrics,
            TransactionOperations.withoutTransaction());
  }

  private SourceFragment source() {
    return fragment(UUID.randomUUID(), "a.pdf", 1, 0, "La clave primaria identifica cada tupla.");
  }

  private ReviewDraft draft(ReviewedQuestion... questions) {
    return ReviewDraft.initial(
        UUID.randomUUID(),
        requestId,
        cohort,
        teacher,
        ModelUsage.none("v1"),
        List.of(questions),
        NOW);
  }

  private ReviewDraft approvedDraft(ReviewedQuestion... questions) {
    return new ReviewDraft(
        UUID.randomUUID(),
        requestId,
        cohort,
        1,
        DraftStatus.APPROVED,
        null,
        teacher,
        ModelUsage.none("v1"),
        List.of(questions),
        teacher,
        NOW,
        NOW);
  }

  private void lockReturns(ReviewDraft draft) {
    when(store.lockLatestForUpdate(cohort, requestId)).thenReturn(Optional.of(draft));
  }

  private DraftReviewService withModel(Function<String, String> responder) {
    var generation =
        new QuestionGenerationService(
            new FragmentSelectionService(new InMemoryGeneratorMaterialAdapter(), VALIDATOR),
            (QuestionModelPort)
                (system, user) ->
                    new ModelInvocationResult(responder.apply(user), "fake", "fake-gen-v1", 10, 5),
            new QuestionJsonReader(new ObjectMapper(), LIMITS),
            VALIDATOR);
    when(provider.getIfAvailable()).thenReturn(generation);
    return service;
  }

  @Test
  void getDraftReturnsTheLatestVersionWhenTheRequestIsReady() {
    var draft = draft(reviewedQuestion(1, ReviewStatus.PENDING, source()));
    when(store.requestStatus(cohort, requestId)).thenReturn(Optional.of(GenerationStatus.READY));
    when(store.findLatest(cohort, requestId)).thenReturn(Optional.of(draft));

    assertThat(service.getDraft(cohort, requestId, null)).isEqualTo(draft);
    verify(store, never()).findByVersion(any(), any(), anyInt());
  }

  @Test
  void getDraftAsksForTheRequestedVersion() {
    var draft = draft(reviewedQuestion(1, ReviewStatus.PENDING, source()));
    when(store.requestStatus(cohort, requestId)).thenReturn(Optional.of(GenerationStatus.READY));
    when(store.findByVersion(cohort, requestId, 2)).thenReturn(Optional.of(draft));

    assertThat(service.getDraft(cohort, requestId, 2)).isEqualTo(draft);
  }

  @Test
  void getDraftOfAnUnknownRequestOrCohortIsNotFound() {
    when(store.requestStatus(cohort, requestId)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.getDraft(cohort, requestId, null))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void getDraftOfARequestThatIsNotReadyIsAConflict() {
    when(store.requestStatus(cohort, requestId))
        .thenReturn(Optional.of(GenerationStatus.GENERATING));

    assertThatThrownBy(() -> service.getDraft(cohort, requestId, null))
        .isInstanceOf(DraftNotReadyException.class);
  }

  @Test
  void aValidEditUpdatesTheQuestionAndReturnsItToPending() {
    var question = reviewedQuestion(1, ReviewStatus.APPROVED, source());
    var draft = draft(question);
    lockReturns(draft);
    when(store.updateQuestion(eq(cohort), eq(draft.id()), any())).thenReturn(true);

    var edited =
        service.editQuestion(
            cohort,
            requestId,
            question.id(),
            new DraftReviewService.EditCommand(
                LONG_STATEMENT, List.of("a", "b", "c", "d"), 2, null, null),
            actor);

    assertThat(edited.reviewStatus()).isEqualTo(ReviewStatus.PENDING);
    assertThat(edited.edited()).isTrue();
    assertThat(edited.statement()).isEqualTo(LONG_STATEMENT);
    assertThat(edited.regenerationsUsed()).isZero();
    var captor = ArgumentCaptor.forClass(ReviewedQuestion.class);
    verify(store).updateQuestion(eq(cohort), eq(draft.id()), captor.capture());
    assertThat(captor.getValue().reviewStatus()).isEqualTo(ReviewStatus.PENDING);
  }

  private ReviewedQuestion structuredQuestion(QuestionAnswer answer) {
    return new ReviewedQuestion(
        UUID.randomUUID(),
        1,
        answer.type(),
        Difficulty.MEDIUM,
        LONG_STATEMENT,
        answer,
        ReviewStatus.PENDING,
        false,
        0,
        List.of(),
        source());
  }

  private ReviewedQuestion editStructured(
      ReviewedQuestion question, DraftReviewService.StructuredEdit structured) {
    var draft = draft(question);
    lockReturns(draft);
    when(store.updateQuestion(eq(cohort), eq(draft.id()), any())).thenReturn(true);
    return service.editQuestion(
        cohort,
        requestId,
        question.id(),
        new DraftReviewService.EditCommand(LONG_STATEMENT, null, null, null, null, structured),
        actor);
  }

  @Test
  void editsTheThreeStructuredTypesThroughTheSameValidation() {
    var matching =
        editStructured(
            structuredQuestion(
                new QuestionAnswer.Matching(
                    List.of(new QuestionAnswer.Pair("A", "1"), new QuestionAnswer.Pair("B", "2")))),
            new DraftReviewService.StructuredEdit(
                List.of(new QuestionAnswer.Pair("Pila", "LIFO"), new QuestionAnswer.Pair("Cola", "FIFO")),
                null,
                null,
                null));
    assertThat(matching.answer())
        .isEqualTo(
            new QuestionAnswer.Matching(
                List.of(new QuestionAnswer.Pair("Pila", "LIFO"), new QuestionAnswer.Pair("Cola", "FIFO"))));

    var ordering =
        editStructured(
            structuredQuestion(new QuestionAnswer.Ordering(List.of("a", "b", "c"))),
            new DraftReviewService.StructuredEdit(null, List.of("c", "b", "a"), null, null));
    assertThat(ordering.answer()).isEqualTo(new QuestionAnswer.Ordering(List.of("c", "b", "a")));

    var missing =
        editStructured(
            structuredQuestion(
                new QuestionAnswer.MissingWord(
                    "Texto con un ___ hueco.", List.of(new QuestionAnswer.Gap(List.of("a", "b"), 0)))),
            new DraftReviewService.StructuredEdit(
                null,
                null,
                "Una pila apila y ___ elementos.",
                List.of(new QuestionAnswer.Gap(List.of("desapila", "encola"), 1))));
    assertThat(missing.answer())
        .isEqualTo(
            new QuestionAnswer.MissingWord(
                "Una pila apila y ___ elementos.",
                List.of(new QuestionAnswer.Gap(List.of("desapila", "encola"), 1))));
    assertThat(missing.edited()).isTrue();
  }

  @Test
  void aStructuredEditWithoutItsFieldsIsRejectedAndNothingIsSaved() {
    var question =
        structuredQuestion(
            new QuestionAnswer.Matching(
                List.of(new QuestionAnswer.Pair("A", "1"), new QuestionAnswer.Pair("B", "2"))));
    lockReturns(draft(question));

    assertThatThrownBy(
            () ->
                service.editQuestion(
                    cohort,
                    requestId,
                    question.id(),
                    new DraftReviewService.EditCommand(LONG_STATEMENT, null, null, null, null),
                    actor))
        .isInstanceOf(InvalidQuestionException.class)
        .hasMessageContaining("pairs");
    var missing =
        structuredQuestion(
            new QuestionAnswer.MissingWord(
                "Texto con un ___ hueco.", List.of(new QuestionAnswer.Gap(List.of("a", "b"), 0))));
    lockReturns(draft(missing));
    assertThatThrownBy(
            () ->
                service.editQuestion(
                    cohort,
                    requestId,
                    missing.id(),
                    new DraftReviewService.EditCommand(
                        LONG_STATEMENT,
                        null,
                        null,
                        null,
                        null,
                        new DraftReviewService.StructuredEdit(
                            null, null, null, List.of(new QuestionAnswer.Gap(List.of("a", "b"), 0)))),
                    actor))
        .isInstanceOf(InvalidQuestionException.class)
        .hasMessageContaining("text");
    verify(store, never()).updateQuestion(any(), any(), any());
  }

  @Test
  void anInvalidOrderingEditOrAnEmptyPairIsRejectedAndNothingIsSaved() {
    var ordering = structuredQuestion(new QuestionAnswer.Ordering(List.of("a", "b", "c")));
    lockReturns(draft(ordering));
    assertThatThrownBy(
            () ->
                service.editQuestion(
                    cohort,
                    requestId,
                    ordering.id(),
                    new DraftReviewService.EditCommand(
                        LONG_STATEMENT,
                        null,
                        null,
                        null,
                        null,
                        new DraftReviewService.StructuredEdit(null, List.of("a", "a"), null, null)),
                    actor))
        .isInstanceOf(InvalidQuestionException.class)
        .hasMessageContaining("orderedItems");

    var matching =
        structuredQuestion(
            new QuestionAnswer.Matching(
                List.of(new QuestionAnswer.Pair("A", "1"), new QuestionAnswer.Pair("B", "2"))));
    lockReturns(draft(matching));
    assertThatThrownBy(
            () ->
                service.editQuestion(
                    cohort,
                    requestId,
                    matching.id(),
                    new DraftReviewService.EditCommand(
                        LONG_STATEMENT,
                        null,
                        null,
                        null,
                        null,
                        new DraftReviewService.StructuredEdit(
                            List.of(new QuestionAnswer.Pair("", ""), new QuestionAnswer.Pair("B", "2")),
                            null,
                            null,
                            null)),
                    actor))
        .isInstanceOf(InvalidQuestionException.class)
        .hasMessageContaining("cada left");
    verify(store, never()).updateQuestion(any(), any(), any());
  }

  @Test
  void aGapWithNullElementsIsRejectedAndNothingIsSaved() {
    var question =
        structuredQuestion(
            new QuestionAnswer.MissingWord(
                "Texto con un ___ hueco.",
                List.of(new QuestionAnswer.Gap(List.of("a", "b"), 0))));
    lockReturns(draft(question));

    assertThatThrownBy(
            () ->
                service.editQuestion(
                    cohort,
                    requestId,
                    question.id(),
                    new DraftReviewService.EditCommand(
                        LONG_STATEMENT,
                        null,
                        null,
                        null,
                        null,
                        new DraftReviewService.StructuredEdit(
                            null,
                            null,
                            "Una pila apila y ___ y ___ elementos.",
                            List.of(
                                new QuestionAnswer.Gap(List.of(), -1),
                                new QuestionAnswer.Gap(List.of("", "b"), 0)))),
                    actor))
        .isInstanceOf(InvalidQuestionException.class)
        .hasMessageContaining("cada hueco debe tener entre")
        .hasMessageContaining("cada opción de un hueco");
    verify(store, never()).updateQuestion(any(), any(), any());
  }

  private static final DraftReviewService.NumericEdit NO_NUMBER = new DraftReviewService.NumericEdit(null, null);

  private static final QuestionAnswer.Cloze CLOZE =
      new QuestionAnswer.Cloze(
          "Una pila ___ y una cola ___.",
          List.of(
              new QuestionAnswer.Blank(BigDecimal.ONE, new QuestionAnswer.SingleWord("apila")),
              new QuestionAnswer.Blank(BigDecimal.ONE, new QuestionAnswer.SingleWord("encola"))));

  private static DraftReviewService.StructuredEdit numericEdit(BigDecimal value, BigDecimal tolerance) {
    return new DraftReviewService.StructuredEdit(
        null, null, null, null, new DraftReviewService.NumericEdit(value, tolerance), null);
  }

  private static DraftReviewService.StructuredEdit clozeEdit(
      String text, List<DraftReviewService.BlankEdit> blanks) {
    return new DraftReviewService.StructuredEdit(null, null, text, null, null, blanks);
  }

  private void assertRejected(
      ReviewedQuestion question, DraftReviewService.StructuredEdit structured, String error) {
    lockReturns(draft(question));
    assertThatThrownBy(
            () ->
                service.editQuestion(
                    cohort,
                    requestId,
                    question.id(),
                    new DraftReviewService.EditCommand(LONG_STATEMENT, null, null, null, null, structured),
                    actor))
        .isInstanceOf(InvalidQuestionException.class)
        .hasMessageContaining(error);
  }

  @Test
  void editsNumericAndClozeThroughTheSameValidation() {
    var numeric =
        editStructured(
            structuredQuestion(new QuestionAnswer.Numeric(BigDecimal.TEN, BigDecimal.ZERO)),
            numericEdit(new BigDecimal("3.5"), new BigDecimal("0.5")));
    assertThat(numeric.answer())
        .isEqualTo(new QuestionAnswer.Numeric(new BigDecimal("3.5"), new BigDecimal("0.5")));

    var cloze =
        editStructured(
            structuredQuestion(CLOZE),
            clozeEdit(
                "Se ___ al superar ___; usa ___.",
                List.of(
                    new DraftReviewService.BlankEdit("SHORT_ANSWER", new BigDecimal("2"), null, null, "pila", null),
                    new DraftReviewService.BlankEdit(
                        "NUMERIC", BigDecimal.ONE, null, null, null,
                        new DraftReviewService.NumericEdit(new BigDecimal("0.75"), BigDecimal.ZERO)),
                    new DraftReviewService.BlankEdit(
                        "MULTIPLE_CHOICE", new BigDecimal("0.5"), List.of("a", "b", "c", "d"), 3, null, NO_NUMBER))));
    assertThat(cloze.answer())
        .isEqualTo(
            new QuestionAnswer.Cloze(
                "Se ___ al superar ___; usa ___.",
                List.of(
                    new QuestionAnswer.Blank(new BigDecimal("2"), new QuestionAnswer.SingleWord("pila")),
                    new QuestionAnswer.Blank(
                        BigDecimal.ONE, new QuestionAnswer.Numeric(new BigDecimal("0.75"), BigDecimal.ZERO)),
                    new QuestionAnswer.Blank(
                        new BigDecimal("0.5"), new QuestionAnswer.Choice(List.of("a", "b", "c", "d"), 3)))));
    assertThat(cloze.edited()).isTrue();
  }

  @Test
  void anInvalidNumericOrClozeEditIsRejectedAndNothingIsSaved() {
    var numeric = structuredQuestion(new QuestionAnswer.Numeric(BigDecimal.TEN, BigDecimal.ZERO));
    assertRejected(numeric, DraftReviewService.StructuredEdit.NONE, "expectedValue debe ser un número");
    assertRejected(numeric, numericEdit(BigDecimal.ONE, new BigDecimal("-1")), "tolerance debe ser");

    var cloze = structuredQuestion(CLOZE);
    assertRejected(cloze, DraftReviewService.StructuredEdit.NONE, "blanks debe tener entre 2 y 5 huecos");
    var word = new DraftReviewService.BlankEdit("SHORT_ANSWER", BigDecimal.ONE, null, null, "pila", null);
    assertRejected(
        cloze,
        clozeEdit("Una pila ___ y una cola ___.", Arrays.asList(word, null)),
        "hueco 2: type debe ser");
    assertRejected(
        cloze,
        clozeEdit(
            "Una pila ___ y una cola ___.",
            List.of(word, new DraftReviewService.BlankEdit("SHORT_ANSWER", null, null, null, "cola", null))),
        "hueco 2: points debe ser un número mayor que 0");
    assertRejected(
        cloze,
        clozeEdit(
            "Una pila ___ y una cola ___.",
            List.of(word, new DraftReviewService.BlankEdit("NUMERIC", BigDecimal.ONE, null, null, null, null))),
        "hueco 2: expectedValue debe ser un número");
    assertRejected(cloze, clozeEdit("Sin huecos en este texto.", List.of(word, word)), "text debe tener un ___");
    verify(store, never()).updateQuestion(any(), any(), any());
  }

  private ReviewedQuestion editOriginal(ReviewedQuestion question, DraftReviewService.EditCommand command) {
    var draft = draft(question);
    lockReturns(draft);
    when(store.updateQuestion(eq(cohort), eq(draft.id()), any())).thenReturn(true);
    return service.editQuestion(cohort, requestId, question.id(), command, actor);
  }

  private void assertOriginalEditRejected(
      ReviewedQuestion question, DraftReviewService.EditCommand command, String error) {
    lockReturns(draft(question));
    assertThatThrownBy(() -> service.editQuestion(cohort, requestId, question.id(), command, actor))
        .isInstanceOf(InvalidQuestionException.class)
        .hasMessageContaining(error);
  }

  @Test
  void editsTrueFalseShortAndOpenAnswersThroughTheSameValidation() {
    var trueFalse =
        editOriginal(
            structuredQuestion(new QuestionAnswer.TrueFalse(true)),
            new DraftReviewService.EditCommand(LONG_STATEMENT, null, null, false, null));
    assertThat(trueFalse.answer()).isEqualTo(new QuestionAnswer.TrueFalse(false));

    var word =
        editOriginal(
            structuredQuestion(new QuestionAnswer.SingleWord("clave")),
            new DraftReviewService.EditCommand(LONG_STATEMENT, null, null, null, "tupla"));
    assertThat(word.answer()).isEqualTo(new QuestionAnswer.SingleWord("tupla"));

    String guide = "Debe decir que la clave primaria identifica cada tupla de la tabla.";
    var essay =
        editOriginal(
            structuredQuestion(new QuestionAnswer.Essay("Debe explicar para qué sirve la clave primaria.")),
            new DraftReviewService.EditCommand(LONG_STATEMENT, null, null, null, guide));
    assertThat(essay.answer()).isEqualTo(new QuestionAnswer.Essay(guide));
    assertThat(List.of(trueFalse, word, essay))
        .allSatisfy(edited -> assertThat(edited.edited()).isTrue());
  }

  @Test
  void anInvalidTrueFalseShortOrOpenEditIsRejectedAndNothingIsSaved() {
    assertOriginalEditRejected(
        structuredQuestion(new QuestionAnswer.TrueFalse(true)),
        new DraftReviewService.EditCommand(LONG_STATEMENT, null, null, null, null),
        "correctAnswer debe ser true o false");
    assertOriginalEditRejected(
        structuredQuestion(new QuestionAnswer.SingleWord("clave")),
        new DraftReviewService.EditCommand(LONG_STATEMENT, null, null, null, "clave primaria"),
        "correctAnswer debe ser una sola palabra");
    assertOriginalEditRejected(
        structuredQuestion(new QuestionAnswer.Essay("Debe explicar para qué sirve la clave primaria.")),
        new DraftReviewService.EditCommand(LONG_STATEMENT, null, null, null, "Muy corta"),
        "expectedAnswer debe tener entre 20 y 1000 caracteres");
    assertOriginalEditRejected(
        structuredQuestion(new QuestionAnswer.TrueFalse(true)),
        new DraftReviewService.EditCommand("Corto", null, null, true, null),
        "statement debe tener entre 10 y 500 caracteres");
    verify(store, never()).updateQuestion(any(), any(), any());
  }

  @Test
  void anInvalidEditIsRejectedAndNothingIsSaved() {
    var question = reviewedQuestion(1, ReviewStatus.PENDING, source());
    var draft = draft(question);
    lockReturns(draft);

    assertThatThrownBy(
            () ->
                service.editQuestion(
                    cohort,
                    requestId,
                    question.id(),
                    new DraftReviewService.EditCommand(
                        LONG_STATEMENT, List.of("a", "a", "c", "d"), 2, null, null),
                    actor))
        .isInstanceOf(InvalidQuestionException.class);
    verify(store, never()).updateQuestion(any(), any(), any());
  }

  @Test
  void anEditOnAnApprovedVersionIsAConflict() {
    var question = reviewedQuestion(1, ReviewStatus.PENDING, source());
    lockReturns(approvedDraft(question));

    assertThatThrownBy(
            () ->
                service.editQuestion(
                    cohort,
                    requestId,
                    question.id(),
                    new DraftReviewService.EditCommand(
                        LONG_STATEMENT, List.of("a", "b", "c", "d"), 0, null, null),
                    actor))
        .isInstanceOf(DraftNotEditableException.class);
    verify(store, never()).updateQuestion(any(), any(), any());
  }

  @Test
  void approvingAFailedQuestionIsRejectedWithViolations() {
    var failed = failedReviewedQuestion(1, source());
    var draft = draft(failed);
    lockReturns(draft);

    assertThatThrownBy(
            () -> service.reviewQuestion(cohort, requestId, failed.id(), ReviewStatus.APPROVED, actor))
        .isInstanceOf(InvalidGenerationRequestException.class);
    verify(store, never()).updateQuestion(any(), any(), any());
  }

  @Test
  void reviewWithoutStatusIsRejectedWithViolationsBeforeTouchingTheStore() {
    var question = reviewedQuestion(1, ReviewStatus.PENDING, source());

    assertThatThrownBy(() -> service.reviewQuestion(cohort, requestId, question.id(), null, actor))
        .isInstanceOf(InvalidGenerationRequestException.class)
        .hasMessageContaining("review_status");
    verifyNoInteractions(store);
  }

  @Test
  void aFailedQuestionCanBeDiscarded() {
    var failed = failedReviewedQuestion(1, source());
    var draft = draft(failed);
    lockReturns(draft);
    when(store.updateQuestion(eq(cohort), eq(draft.id()), any())).thenReturn(true);

    var updated =
        service.reviewQuestion(cohort, requestId, failed.id(), ReviewStatus.DISCARDED, actor);

    assertThat(updated.reviewStatus()).isEqualTo(ReviewStatus.DISCARDED);
  }

  @Test
  void regenerationCallsAreAttributedToTheCourseAndTheTeacherThatRegenerates() {
    var question = reviewedQuestion(1, ReviewStatus.PENDING, source());
    var draft = draft(question);
    lockReturns(draft);
    when(store.updateQuestion(eq(cohort), eq(draft.id()), any())).thenReturn(true);
    var seen = new java.util.ArrayList<AiCallAttribution>();
    withModel(
        prompt -> {
          seen.add(AiCallScope.current());
          return "{\"type\":\"MULTIPLE_CHOICE\",\"statement\":\"" + LONG_STATEMENT
              + "\",\"options\":[\"a\",\"b\",\"c\",\"d\"],\"correctOptionIndex\":1}";
        });

    service.regenerateQuestion(cohort, requestId, question.id(), actor);

    assertThat(seen).isNotEmpty();
    assertThat(seen)
        .allSatisfy(
            attribution -> {
              assertThat(attribution.domain()).isEqualTo(AiCallDomain.GENERATOR);
              assertThat(attribution.courseCohortId()).isEqualTo(cohort);
              assertThat(attribution.userId()).isEqualTo(teacher);
            });
    assertThat(AiCallScope.current()).isEqualTo(AiCallAttribution.NONE);
  }

  /** Un pedido que le pidió 5 opciones y 2 correctas a su pregunta 1. */
  private void requestAsksForFiveOptionsAndTwoCorrect() {
    when(store.regenerationContext(cohort, requestId))
        .thenReturn(
            java.util.Optional.of(
                new GenerationDraftStore.RegenerationContext(
                    null,
                    null,
                    List.of(
                        new ar.edu.utn.frc.tup.piv.llm.domain.generator.TypeDistribution(
                            ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionType.MULTIPLE_CHOICE,
                            1,
                            0,
                            0,
                            List.of(
                                new ar.edu.utn.frc.tup.piv.llm.domain.generator.ChoiceConfig(
                                    5, 2)))))));
  }

  @Test
  void aQuestionAfterAFailedOneKeepsItsOwnShape() {
    var type = ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionType.MULTIPLE_CHOICE;
    var difficulty = reviewedQuestion(1, ReviewStatus.PENDING, source()).difficulty();
    var failed =
        new ReviewedQuestion(
            UUID.randomUUID(), 1, type, difficulty, null, null, ReviewStatus.PENDING, false, 0,
            List.of("fallo del modelo"), source());
    var question =
        new ReviewedQuestion(
            UUID.randomUUID(), 2, type, difficulty, LONG_STATEMENT,
            new QuestionAnswer.Choice(List.of("a", "b", "c", "d", "e"), List.of(0, 1)),
            ReviewStatus.PENDING, false, 0, List.of(), source());
    var draft = draft(failed, question);
    lockReturns(draft);
    when(store.updateQuestion(eq(cohort), eq(draft.id()), any())).thenReturn(true);
    when(store.regenerationContext(cohort, requestId))
        .thenReturn(
            java.util.Optional.of(
                new GenerationDraftStore.RegenerationContext(
                    null,
                    null,
                    List.of(
                        new ar.edu.utn.frc.tup.piv.llm.domain.generator.TypeDistribution(
                            type,
                            2,
                            0,
                            0,
                            List.of(
                                new ar.edu.utn.frc.tup.piv.llm.domain.generator.ChoiceConfig(4, 1),
                                new ar.edu.utn.frc.tup.piv.llm.domain.generator.ChoiceConfig(
                                    5, 2)))))));

    var updated =
        service.editQuestion(
            cohort,
            requestId,
            question.id(),
            new DraftReviewService.EditCommand(
                LONG_STATEMENT,
                List.of("v", "w", "x", "y", "z"),
                null,
                null,
                null,
                new DraftReviewService.StructuredEdit(
                    null, null, null, null, null, null, List.of(2, 4))),
            actor);

    assertThat(updated.answer())
        .isEqualTo(new QuestionAnswer.Choice(List.of("v", "w", "x", "y", "z"), List.of(2, 4)));
  }

  @Test
  void anEditKeepsTheShapeItsRequestAskedFor() {
    var question =
        new ReviewedQuestion(
            UUID.randomUUID(),
            1,
            ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionType.MULTIPLE_CHOICE,
            reviewedQuestion(1, ReviewStatus.PENDING, source()).difficulty(),
            LONG_STATEMENT,
            new QuestionAnswer.Choice(List.of("a", "b", "c", "d", "e"), List.of(0, 1)),
            ReviewStatus.PENDING,
            false,
            0,
            List.of(),
            source());
    var draft = draft(question);
    lockReturns(draft);
    when(store.updateQuestion(eq(cohort), eq(draft.id()), any())).thenReturn(true);
    requestAsksForFiveOptionsAndTwoCorrect();

    var updated =
        service.editQuestion(
            cohort,
            requestId,
            question.id(),
            new DraftReviewService.EditCommand(
                LONG_STATEMENT,
                List.of("v", "w", "x", "y", "z"),
                null,
                null,
                null,
                new DraftReviewService.StructuredEdit(
                    null, null, null, null, null, null, List.of(2, 4))),
            actor);

    assertThat(updated.answer())
        .isEqualTo(new QuestionAnswer.Choice(List.of("v", "w", "x", "y", "z"), List.of(2, 4)));
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () ->
                service.editQuestion(
                    cohort,
                    requestId,
                    question.id(),
                    new DraftReviewService.EditCommand(
                        LONG_STATEMENT, List.of("a", "b", "c", "d"), 0, null, null),
                    actor))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.generator.InvalidQuestionException.class);
  }

  @Test
  void regeneratingAsksForTheShapeOfItsRequest() {
    var question = reviewedQuestion(1, ReviewStatus.PENDING, source());
    var draft = draft(question);
    lockReturns(draft);
    when(store.updateQuestion(eq(cohort), eq(draft.id()), any())).thenReturn(true);
    requestAsksForFiveOptionsAndTwoCorrect();
    withModel(prompt -> {
      assertThat(prompt).contains("con 5 opciones distintas y exactamente 2 correctas");
      return "{\"type\":\"MULTIPLE_CHOICE\",\"statement\":\"" + LONG_STATEMENT
          + "\",\"options\":[\"a\",\"b\",\"c\",\"d\",\"e\"],\"correctOptionIndexes\":[1,3]}";
    });

    var updated = service.regenerateQuestion(cohort, requestId, question.id(), actor);

    assertThat(updated.answer())
        .isEqualTo(new QuestionAnswer.Choice(List.of("a", "b", "c", "d", "e"), List.of(1, 3)));
  }

  @Test
  void regenerateReplacesTheQuestionAndConsumesOneAttempt() {
    var question = reviewedQuestion(1, ReviewStatus.PENDING, source());
    var draft = draft(question);
    lockReturns(draft);
    when(store.updateQuestion(eq(cohort), eq(draft.id()), any())).thenReturn(true);
    withModel(prompt -> "{\"type\":\"MULTIPLE_CHOICE\",\"statement\":\"" + LONG_STATEMENT
        + "\",\"options\":[\"a\",\"b\",\"c\",\"d\"],\"correctOptionIndex\":1}");

    var updated = service.regenerateQuestion(cohort, requestId, question.id(), actor);

    assertThat(updated.regenerationsUsed()).isEqualTo(1);
    assertThat(updated.reviewStatus()).isEqualTo(ReviewStatus.PENDING);
    assertThat(updated.statement()).isEqualTo(LONG_STATEMENT);
  }

  @Test
  void regenerateKeepsTheFocusTopicAndInstructionsOfTheOriginalRequest() {
    var question = reviewedQuestion(1, ReviewStatus.PENDING, source());
    var draft = draft(question);
    lockReturns(draft);
    when(store.updateQuestion(eq(cohort), eq(draft.id()), any())).thenReturn(true);
    when(store.regenerationContext(cohort, requestId))
        .thenReturn(
            Optional.of(
                new GenerationDraftStore.RegenerationContext("recursividad", "sin código")));
    var prompts = new ArrayList<String>();
    withModel(
        prompt -> {
          prompts.add(prompt);
          return "{\"type\":\"MULTIPLE_CHOICE\",\"statement\":\"" + LONG_STATEMENT
              + "\",\"options\":[\"a\",\"b\",\"c\",\"d\"],\"correctOptionIndex\":1}";
        });

    service.regenerateQuestion(cohort, requestId, question.id(), actor);

    assertThat(prompts).isNotEmpty();
    assertThat(prompts.get(0)).contains("recursividad").contains("sin código");
  }

  @Test
  void aFailedRegenerationConsumesOneAttemptAndKeepsTheQuestion() {
    var question = reviewedQuestion(1, ReviewStatus.PENDING, source());
    var draft = draft(question);
    lockReturns(draft);
    when(store.updateQuestion(eq(cohort), eq(draft.id()), any())).thenReturn(true);
    withModel(prompt -> "{}");

    var updated = service.regenerateQuestion(cohort, requestId, question.id(), actor);

    assertThat(updated.regenerationsUsed()).isEqualTo(1);
    assertThat(updated.failureReasons()).isNotEmpty();
    assertThat(updated.answer()).isEqualTo(question.answer());
  }

  @Test
  void regenerateAtTheLimitIsRejectedWithoutTouchingTheQuestion() {
    var base = reviewedQuestion(1, ReviewStatus.PENDING, source());
    var exhausted =
        new ReviewedQuestion(
            base.id(),
            base.position(),
            base.type(),
            base.difficulty(),
            base.statement(),
            base.answer(),
            ReviewStatus.PENDING,
            false,
            3,
            List.of(),
            base.source());
    var draft = draft(exhausted);
    lockReturns(draft);

    assertThatThrownBy(
            () -> service.regenerateQuestion(cohort, requestId, exhausted.id(), actor))
        .isInstanceOf(RegenerationLimitReachedException.class);
    verify(provider, never()).getIfAvailable();
    verify(store, never()).updateQuestion(any(), any(), any());
  }

  @Test
  void approveMarksTheDraftAndStoresTheCounts() {
    var draft =
        draft(
            reviewedQuestion(1, ReviewStatus.APPROVED, source()),
            reviewedQuestion(2, ReviewStatus.DISCARDED, source()));
    lockReturns(draft);
    when(store.markApproved(eq(cohort), eq(draft.id()), any())).thenReturn(true);

    var approved = service.approve(cohort, requestId, false, actor);

    assertThat(approved.status()).isEqualTo(DraftStatus.APPROVED);
    assertThat(approved.approvedBy()).isEqualTo(teacher);
    assertThat(approved.approvedAt()).isEqualTo(NOW);
    assertThat(approved.approvedCount()).isEqualTo(1);
    assertThat(approved.discardedCount()).isEqualTo(1);
    var captor = ArgumentCaptor.forClass(GenerationDraftStore.DraftApproval.class);
    verify(store).markApproved(eq(cohort), eq(draft.id()), captor.capture());
    assertThat(captor.getValue().approvedBy()).isEqualTo(teacher);
    assertThat(captor.getValue().approvedCount()).isEqualTo(1);
    assertThat(captor.getValue().discardedCount()).isEqualTo(1);
  }

  @Test
  void approveWithPendingQuestionsIsRejectedAndChangesNothing() {
    var draft = draft(reviewedQuestion(1, ReviewStatus.PENDING, source()));
    lockReturns(draft);

    assertThatThrownBy(() -> service.approve(cohort, requestId, false, actor))
        .isInstanceOf(PendingQuestionsException.class);
    verify(store, never()).markApproved(any(), any(), any());
  }

  @Test
  void approveWithoutAnApprovedQuestionIsRejected() {
    var draft = draft(reviewedQuestion(1, ReviewStatus.DISCARDED, source()));
    lockReturns(draft);

    assertThatThrownBy(() -> service.approve(cohort, requestId, false, actor))
        .satisfies(error -> CodedAssertions.assertCoded(
            error, "LLM_DRAFT_NO_APPROVED_QUESTIONS", HttpStatus.CONFLICT))
        .hasMessage("Debe haber al menos una pregunta aprobada");
    verify(store, never()).markApproved(any(), any(), any());
  }

  @Test
  void approveWithARetiredSourceIsRejectedWithoutAcknowledgement() {
    var draft = draft(reviewedQuestion(1, ReviewStatus.APPROVED, source()));
    lockReturns(draft);
    var port = mock(GeneratorMaterialPort.class);
    when(material.getIfAvailable()).thenReturn(port);
    when(port.activeDocuments(eq(cohort), any())).thenReturn(List.of());

    assertThatThrownBy(() -> service.approve(cohort, requestId, false, actor))
        .isInstanceOf(RetiredSourcesException.class);
    verify(store, never()).markApproved(any(), any(), any());
  }

  @Test
  void approveWithARetiredSourceAndAcknowledgementSucceeds() {
    var draft = draft(reviewedQuestion(1, ReviewStatus.APPROVED, source()));
    lockReturns(draft);
    var port = mock(GeneratorMaterialPort.class);
    when(material.getIfAvailable()).thenReturn(port);
    when(port.activeDocuments(eq(cohort), any())).thenReturn(List.of());
    when(store.markApproved(eq(cohort), eq(draft.id()), any())).thenReturn(true);

    var approved = service.approve(cohort, requestId, true, actor);

    assertThat(approved.status()).isEqualTo(DraftStatus.APPROVED);
    verify(store).markApproved(eq(cohort), eq(draft.id()), any());
  }

  @Test
  void createVersionCopiesTheQuestionsWithTheirStatusAndCounter() {
    var base = reviewedQuestion(1, ReviewStatus.APPROVED, source());
    var approved = approvedDraft(base);
    lockReturns(approved);
    when(store.createNextVersion(any())).thenAnswer(call -> call.getArgument(0));

    var created = service.createVersion(cohort, requestId, actor);

    assertThat(created.version()).isEqualTo(2);
    assertThat(created.status()).isEqualTo(DraftStatus.IN_REVIEW);
    assertThat(created.questions()).hasSize(1);
    assertThat(created.questions().get(0).reviewStatus()).isEqualTo(ReviewStatus.APPROVED);
    assertThat(created.questions().get(0).regenerationsUsed()).isZero();
    verify(store).createNextVersion(any());
  }

  @Test
  void createVersionWithAnotherVersionInReviewIsRejected() {
    var draft = draft(reviewedQuestion(1, ReviewStatus.APPROVED, source()));
    lockReturns(draft);

    assertThatThrownBy(() -> service.createVersion(cohort, requestId, actor))
        .isInstanceOf(DraftVersionInReviewException.class);
    verify(store, never()).createNextVersion(any());
  }

  @Test
  void regenerateWithoutTheRealProducerIsUnavailable() {
    var question = reviewedQuestion(1, ReviewStatus.PENDING, source());
    var draft = draft(question);
    lockReturns(draft);

    assertThatThrownBy(() -> service.regenerateQuestion(cohort, requestId, question.id(), actor))
        .isInstanceOf(ProviderUnavailableException.class);
    verify(store, never()).updateQuestion(any(), any(), any());
  }

  @Test
  void anEditRecordsAnEventWithActorStateAndTrace() {
    var question = reviewedQuestion(1, ReviewStatus.PENDING, source());
    var draft = draft(question);
    lockReturns(draft);
    when(store.updateQuestion(eq(cohort), eq(draft.id()), any())).thenReturn(true);

    service.editQuestion(
        cohort,
        requestId,
        question.id(),
        new DraftReviewService.EditCommand(LONG_STATEMENT, List.of("a", "b", "c", "d"), 1, null, null),
        actor);

    var event = recordedEvent();
    assertThat(event.action()).isEqualTo(ReviewAction.EDITED);
    assertThat(event.actorId()).isEqualTo(teacher);
    assertThat(event.requestId()).isEqualTo("req-1");
    assertThat(event.traceparent()).startsWith("00-");
    assertThat(event.beforeState()).contains("PENDING");
    assertThat(event.afterState()).contains("PENDING");
  }

  @Test
  void reviewingAQuestionRecordsTheDecisionAndTheMetric() {
    var question = reviewedQuestion(1, ReviewStatus.PENDING, source());
    var draft = draft(question);
    lockReturns(draft);
    when(store.updateQuestion(eq(cohort), eq(draft.id()), any())).thenReturn(true);

    service.reviewQuestion(cohort, requestId, question.id(), ReviewStatus.APPROVED, actor);

    assertThat(recordedEvent().action()).isEqualTo(ReviewAction.APPROVED);
    assertThat(decisionCount("approved")).isEqualTo(1.0);
  }

  @Test
  void approvingRecordsTheSetEventWithTheAcknowledgement() {
    var draft = draft(reviewedQuestion(1, ReviewStatus.APPROVED, source()));
    lockReturns(draft);
    when(store.markApproved(eq(cohort), eq(draft.id()), any())).thenReturn(true);

    service.approve(cohort, requestId, true, actor);

    var event = recordedEvent();
    assertThat(event.action()).isEqualTo(ReviewAction.SET_APPROVED);
    assertThat(event.questionId()).isNull();
    assertThat(event.afterState()).contains("retired_sources_acknowledged").contains("true");
  }

  @Test
  void creatingAVersionRecordsTheEvent() {
    var approved = approvedDraft(reviewedQuestion(1, ReviewStatus.APPROVED, source()));
    lockReturns(approved);
    when(store.createNextVersion(any())).thenAnswer(call -> call.getArgument(0));

    service.createVersion(cohort, requestId, actor);

    var event = recordedEvent();
    assertThat(event.action()).isEqualTo(ReviewAction.VERSION_CREATED);
    assertThat(event.questionId()).isNull();
  }

  @Test
  void tracedRestoresTheRequestContextInsteadOfClearingIt() {
    var question = reviewedQuestion(1, ReviewStatus.PENDING, source());
    var draft = draft(question);
    lockReturns(draft);
    when(store.updateQuestion(eq(cohort), eq(draft.id()), any())).thenReturn(true);
    MDC.put("traceId", "abc");
    MDC.put("requestId", "previous");

    try {
      service.reviewQuestion(cohort, requestId, question.id(), ReviewStatus.PENDING, actor);

      assertThat(MDC.get("traceId")).isEqualTo("abc");
      assertThat(MDC.get("requestId")).isEqualTo("previous");
    } finally {
      MDC.clear();
    }
  }

  private ReviewEvent recordedEvent() {
    var captor = ArgumentCaptor.forClass(ReviewEvent.class);
    verify(store).recordReviewEvent(captor.capture());
    return captor.getValue();
  }

  private double decisionCount(String status) {
    var counter =
        registry
            .find(GeneratorReviewMetrics.DECISIONS)
            .tag("review_status", status)
            .counter();
    return counter == null ? 0 : counter.count();
  }

  @Test
  void regenerateFailsWhenTheQuestionChangedWhileTheModelWasRunning() {
    var before = reviewedQuestion(1, ReviewStatus.PENDING, source());
    var draftBefore = draft(before);
    var edited =
        new ReviewedQuestion(
            before.id(),
            before.position(),
            before.type(),
            before.difficulty(),
            "¿Un enunciado que el docente editó mientras tanto?",
            before.answer(),
            ReviewStatus.PENDING,
            true,
            before.regenerationsUsed(),
            List.of(),
            before.source());
    var draftAfter = draft(edited);
    when(store.lockLatestForUpdate(cohort, requestId))
        .thenReturn(Optional.of(draftBefore), Optional.of(draftAfter));
    withModel(prompt -> "{\"type\":\"MULTIPLE_CHOICE\",\"statement\":\"" + LONG_STATEMENT
        + "\",\"options\":[\"a\",\"b\",\"c\",\"d\"],\"correctOptionIndex\":1}");

    assertThatThrownBy(() -> service.regenerateQuestion(cohort, requestId, before.id(), actor))
        .isInstanceOf(DraftNotEditableException.class);
    verify(store, never()).updateQuestion(any(), any(), any());
  }

  @Test
  void approveIgnoresRetiredSourcesOfDiscardedQuestions() {
    var kept = reviewedQuestion(1, ReviewStatus.APPROVED, source());
    var discarded = reviewedQuestion(2, ReviewStatus.DISCARDED, source());
    var draft = draft(kept, discarded);
    lockReturns(draft);
    var port = mock(GeneratorMaterialPort.class);
    when(material.getIfAvailable()).thenReturn(port);
    when(port.activeDocuments(eq(cohort), any()))
        .thenReturn(List.of(new MaterialDocument(kept.source().documentId(), "a.pdf", 1)));
    when(store.markApproved(eq(cohort), eq(draft.id()), any())).thenReturn(true);

    var approved = service.approve(cohort, requestId, false, actor);

    assertThat(approved.status()).isEqualTo(DraftStatus.APPROVED);
  }
}
