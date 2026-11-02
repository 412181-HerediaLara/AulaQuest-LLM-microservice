package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GeneratorGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.DraftReviewService;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GenerationJobsEnabled;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.UntrustedTextScreen;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.Difficulty;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DraftStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionAnswer;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionType;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewedQuestion;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * EP-11·H03: el docente consulta, edita, descarta, regenera y aprueba las
 * preguntas del borrador. Lo revisa cualquier docente del curso-cohorte: quien
 * no lo es recibe el mismo 404 que ante un borrador inexistente, sin datos del
 * borrador. Los cuerpos y respuestas van en snake_case.
 */
@RestController
@GenerationJobsEnabled
@RequestMapping(
    "${app.api.private-path}/v1/courses/{courseCohortId}/generation-requests"
        + "/{generationRequestId}/draft")
public class GenerationDraftController {

  /** Permission and service scope for this operation. */
  private static final String GENERATOR_MANAGE = "llm.generator.manage";


  /** Authorization rule for these endpoints. */
  private static final String AUTHZ_PERMISSION_LLM_GENERATION_WRITE = "llm.generation.write";
  /** Filtro de texto no confiable, usado para marcar fragmentos del material. */
  private static final UntrustedTextScreen TEXT_SCREEN = new UntrustedTextScreen();

  /** Casos de uso de la revisión del borrador. */
  private final DraftReviewService service;
  /** Resuelve la identidad autenticada a partir de los headers del Gateway. */
  private final GeneratorGatewayAuthorization authorization;
  /** Verifica que el actor sea docente del curso-cohorte. */
  private final CourseAuthorization courses;
  /** Prefijo de las rutas privadas, para armar el {@code Location}. */
  private final String privatePath;
  /** Guarda que verifica si el curso tiene IA habilitada. */
  private final CourseAiGuard guard;

  /**
   * Crea el controller con guarda permisiva por defecto.
   *
   * @param serviceParam casos de uso de la revisión
   * @param authorizationParam resolución de identidad desde los headers
   * @param coursesParam verificación de rol docente sobre el curso-cohorte
   * @param privatePathParam prefijo de las rutas privadas
   */
  public GenerationDraftController(
      DraftReviewService serviceParam,
      GeneratorGatewayAuthorization authorizationParam,
      CourseAuthorization coursesParam,
      @Value("${app.api.private-path}") String privatePathParam) {
    this(
        serviceParam,
        authorizationParam,
        coursesParam,
        privatePathParam,
        new CourseAiGuard(id -> CourseAiMode.AI_ENABLED));
  }

  /** @param serviceParam casos de uso de la revisión
   * @param authorizationParam resolución de identidad desde los headers
   * @param coursesParam verificación de rol docente sobre el curso-cohorte
   * @param privatePathParam prefijo de las rutas privadas
   * @param guardParam guarda que verifica el modo de IA del curso */
  @Autowired
  public GenerationDraftController(
      DraftReviewService serviceParam,
      GeneratorGatewayAuthorization authorizationParam,
      CourseAuthorization coursesParam,
      @Value("${app.api.private-path}") String privatePathParam,
      CourseAiGuard guardParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
    this.courses = coursesParam;
    this.privatePath = privatePathParam;
    this.guard = guardParam;
  }

  /** @param courseCohortId curso-cohorte
   * @param generationRequestId pedido de generación
   * @param version versión pedida, opcional
   * @return el borrador con sus preguntas */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.generation.read",
      legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE},
      serviceScopes = {GENERATOR_MANAGE})
  @GetMapping
  public DraftResponse get(
      @PathVariable UUID courseCohortId,
      @PathVariable UUID generationRequestId,
      @RequestParam(name = "version", required = false) Integer version) {
    authorize(courseCohortId);
    return DraftResponse.of(service.getDraft(courseCohortId, generationRequestId, version));
  }

  /** @param courseCohortId curso-cohorte
   * @param generationRequestId pedido de generación
   * @param questionId pregunta a editar
   * @param body nuevo contenido
   * @return la pregunta editada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_GENERATION_WRITE,
      legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE},
      serviceScopes = {GENERATOR_MANAGE})
  @PatchMapping("/questions/{questionId}")
  public QuestionResponse edit(
      @PathVariable UUID courseCohortId,
      @PathVariable UUID generationRequestId,
      @PathVariable UUID questionId,
      @RequestBody EditBody body) {
    CallerIdentity actor = authorize(courseCohortId);
    return QuestionResponse.of(
        service.editQuestion(
            courseCohortId, generationRequestId, questionId, body.toCommand(), actor));
  }

  /** @param courseCohortId curso-cohorte
   * @param generationRequestId pedido de generación
   * @param questionId pregunta a marcar
   * @param body nuevo estado de revisión
   * @return la pregunta actualizada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_GENERATION_WRITE,
      legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE},
      serviceScopes = {GENERATOR_MANAGE})
  @PutMapping("/questions/{questionId}/review")
  public QuestionResponse review(
      @PathVariable UUID courseCohortId,
      @PathVariable UUID generationRequestId,
      @PathVariable UUID questionId,
      @RequestBody ReviewBody body) {
    CallerIdentity actor = authorize(courseCohortId);
    return QuestionResponse.of(
        service.reviewQuestion(
            courseCohortId, generationRequestId, questionId, body.reviewStatus(), actor));
  }

  /** @param courseCohortId curso-cohorte
   * @param generationRequestId pedido de generación
   * @param questionId pregunta a regenerar
   * @return la pregunta regenerada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_GENERATION_WRITE,
      legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE},
      serviceScopes = {GENERATOR_MANAGE})
  @PostMapping("/questions/{questionId}/regeneration")
  public QuestionResponse regenerate(
      @PathVariable UUID courseCohortId,
      @PathVariable UUID generationRequestId,
      @PathVariable UUID questionId) {
    CallerIdentity actor = authorize(courseCohortId);
    guard.requireAi(courseCohortId, AiCallDomain.GENERATOR);
    return QuestionResponse.of(
        service.regenerateQuestion(courseCohortId, generationRequestId, questionId, actor));
  }

  /** @param courseCohortId curso-cohorte
   * @param generationRequestId pedido de generación
   * @param body opciones de aprobación, opcional
   * @return el borrador aprobado */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_GENERATION_WRITE,
      legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE},
      serviceScopes = {GENERATOR_MANAGE})
  @PostMapping("/approval")
  public DraftResponse approve(
      @PathVariable UUID courseCohortId,
      @PathVariable UUID generationRequestId,
      @RequestBody(required = false) ApproveBody body) {
    CallerIdentity actor = authorize(courseCohortId);
    boolean ack = body != null && Boolean.TRUE.equals(body.acknowledgeRetiredSources());
    return DraftResponse.of(
        service.approve(courseCohortId, generationRequestId, ack, actor));
  }

  /** @param courseCohortId curso-cohorte
   * @param generationRequestId pedido de generación
   * @return 201 con la versión nueva y su {@code Location} */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_GENERATION_WRITE,
      legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE},
      serviceScopes = {GENERATOR_MANAGE})
  @PostMapping("/versions")
  public ResponseEntity<DraftResponse> createVersion(
      @PathVariable UUID courseCohortId, @PathVariable UUID generationRequestId) {
    CallerIdentity actor = authorize(courseCohortId);
    ReviewDraft created = service.createVersion(courseCohortId, generationRequestId, actor);
    URI location =
        URI.create(
            privatePath
                + "/v1/courses/"
                + courseCohortId
                + "/generation-requests/"
                + generationRequestId
                + "/draft?version="
                + created.version());
    return ResponseEntity.created(location).body(DraftResponse.of(created));
  }

  private CallerIdentity authorize(UUID courseCohortId) {
    CallerIdentity actor = authorization.require();
    try {
      courses.requireGenerationTeacher(courseCohortId, actor);
    } catch (CodedException exception) {
      if (LlmErrorCode.statusOf(exception) == HttpStatus.FORBIDDEN) {
        throw notFoundWithCause(exception);
      }
      throw exception;
    }
    return actor;
  }

  // Mismo 404 que un borrador inexistente: el 403 de la autorización no se
  // filtra.
  private static ResourceNotFoundException notFoundWithCause(Throwable cause) {
    ResourceNotFoundException notFound =
        new ResourceNotFoundException(DraftReviewService.NOT_FOUND_MESSAGE);
    notFound.initCause(cause);
    return notFound;
  }

  // Cuerpo de la edición manual, en snake_case (ver EditDraftQuestion).
  public record EditBody(
      String statement,
      List<String> options,
      @JsonProperty("correct_option_index") Integer correctOptionIndex,
      @JsonProperty("correct_answer") Boolean correctAnswer,
      @JsonProperty("expected_answer") String expectedAnswer,
      List<PairBody> pairs,
      @JsonProperty("ordered_items") List<String> orderedItems,
      String text,
      List<GapBody> gaps,
      @JsonProperty("expected_value") BigDecimal expectedValue,
      BigDecimal tolerance,
      List<BlankBody> blanks,
      @JsonProperty("correct_option_indexes") List<Integer> correctOptionIndexes) {

    DraftReviewService.EditCommand toCommand() {
      return new DraftReviewService.EditCommand(
          statement,
          options,
          correctOptionIndex,
          correctAnswer,
          expectedAnswer,
          new DraftReviewService.StructuredEdit(
              pairs == null ? null : pairs.stream().map(PairBody::toPair).toList(),
              orderedItems,
              text,
              gaps == null ? null : gaps.stream().map(GapBody::toGap).toList(),
              new DraftReviewService.NumericEdit(expectedValue, tolerance),
              blanks == null ? null : blanks.stream().map(BlankBody::toEdit).toList(),
              correctOptionIndexes));
    }
  }

  // Hueco de Cloze, en snake_case (ver DraftQuestionBlank).
  // Solo viajan los campos de su tipo.
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record BlankBody(
      String type,
      BigDecimal points,
      List<String> options,
      @JsonProperty("correct_option_index") Integer correctOptionIndex,
      @JsonProperty("expected_answer") String expectedAnswer,
      @JsonProperty("expected_value") BigDecimal expectedValue,
      BigDecimal tolerance) {

    // Un hueco nulo llega como null y la validación lo rechaza con 400.
    static DraftReviewService.BlankEdit toEdit(BlankBody body) {
      if (body == null) {
        return null;
      }
      return new DraftReviewService.BlankEdit(
          body.type,
          body.points,
          body.options,
          body.correctOptionIndex,
          body.expectedAnswer,
          new DraftReviewService.NumericEdit(body.expectedValue, body.tolerance));
    }

    static BlankBody of(QuestionAnswer.Blank blank) {
      String type = blank.type().name();
      return switch (blank.answer()) {
        case QuestionAnswer.Choice choice ->
            new BlankBody(type, blank.points(), choice.options(), choice.correctIndex(), null, null, null);
        case QuestionAnswer.SingleWord word ->
            new BlankBody(type, blank.points(), null, null, word.key(), null, null);
        case QuestionAnswer.Numeric numeric ->
            new BlankBody(
                type, blank.points(), null, null, null, numeric.expectedValue(), numeric.tolerance());
        default -> new BlankBody(type, blank.points(), null, null, null, null, null);
      };
    }
  }

  // Par de emparejar, en snake_case (ver DraftQuestion.pairs).
  public record PairBody(String left, String right) {

    // Un par nulo llega vacío y la validación lo rechaza con 400.
    static QuestionAnswer.Pair toPair(PairBody body) {
      return body == null ? new QuestionAnswer.Pair("", "") : new QuestionAnswer.Pair(body.left, body.right);
    }

    static PairBody of(QuestionAnswer.Pair pair) {
      return new PairBody(pair.left(), pair.right());
    }
  }

  // Hueco de completar, en snake_case (ver DraftQuestion.gaps).
  public record GapBody(
      List<String> options, @JsonProperty("correct_index") Integer correctIndex) {

    // Un hueco u opción nulos llegan vacíos y la validación los rechaza.
    static QuestionAnswer.Gap toGap(GapBody body) {
      if (body == null) {
        return new QuestionAnswer.Gap(List.of(), -1);
      }
      List<String> options =
          body.options == null
              ? List.of()
              : body.options.stream().map(option -> option == null ? "" : option).toList();
      return new QuestionAnswer.Gap(options, body.correctIndex == null ? -1 : body.correctIndex);
    }

    static GapBody of(QuestionAnswer.Gap gap) {
      return new GapBody(gap.options(), gap.correctIndex());
    }
  }

  // Cuerpo del dictamen de revisión, en snake_case (ver ReviewDraftQuestion).
  public record ReviewBody(@JsonProperty("review_status") ReviewStatus reviewStatus) { }

  // Cuerpo de la aprobación del conjunto, en snake_case (ver ApproveDraft).
  public record ApproveBody(
      @JsonProperty("acknowledge_retired_sources") Boolean acknowledgeRetiredSources) { }

  // Borrador completo, en snake_case (ver GenerationDraft).
  public record DraftResponse(
      @JsonProperty("generation_request_id") UUID generationRequestId,
      int version,
      DraftStatus status,
      List<QuestionResponse> questions,
      Counts counts,
      @JsonProperty("created_at") Instant createdAt,
      @JsonProperty("approved_by") UUID approvedBy,
      @JsonProperty("approved_at") Instant approvedAt) {

    static DraftResponse of(ReviewDraft draft) {
      return new DraftResponse(
          draft.generationRequestId(),
          draft.version(),
          draft.status(),
          draft.questions().stream().map(QuestionResponse::of).toList(),
          new Counts(draft.pendingCount(), draft.approvedCount(), draft.discardedCount()),
          draft.createdAt(),
          draft.approvedBy(),
          draft.approvedAt());
    }
  }

  // Conteos por estado de revisión (ver GenerationDraft.counts).
  public record Counts(int pending, int approved, int discarded) { }

  // Pregunta individual del borrador, en snake_case (ver DraftQuestion).
  public record QuestionResponse(
      UUID id,
      int position,
      QuestionType type,
      Difficulty difficulty,
      String statement,
      List<String> options,
      @JsonProperty("correct_option_index") Integer correctOptionIndex,
      @JsonInclude(JsonInclude.Include.NON_NULL)
      @JsonProperty("correct_option_indexes")
      List<Integer> correctOptionIndexes,
      @JsonProperty("correct_answer") Boolean correctAnswer,
      @JsonProperty("expected_answer") String expectedAnswer,
      List<PairBody> pairs,
      @JsonProperty("ordered_items") List<String> orderedItems,
      String text,
      List<GapBody> gaps,
      @JsonProperty("expected_value") BigDecimal expectedValue,
      BigDecimal tolerance,
      List<BlankBody> blanks,
      @JsonProperty("review_status") ReviewStatus reviewStatus,
      boolean edited,
      @JsonProperty("regenerations_used") int regenerationsUsed,
      @JsonProperty("regenerations_left") int regenerationsLeft,
      @JsonProperty("generation_failed") boolean generationFailed,
      @JsonProperty("failure_reasons") List<String> failureReasons,
      SourceResponse source) {

    static QuestionResponse of(ReviewedQuestion question) {
      List<String> options = null;
      Integer correctOptionIndex = null;
      List<Integer> correctOptionIndexes = null;
      Boolean correctAnswer = null;
      String expectedAnswer = null;
      if (question.answer() instanceof QuestionAnswer.Choice choice) {
        options = choice.options();
        // Con varias correctas no hay un índice único que informar.
        if (choice.hasSeveralCorrect()) {
          correctOptionIndexes = choice.correctIndexes();
        } else {
          correctOptionIndex = choice.correctIndex();
        }
      } else if (question.answer() instanceof QuestionAnswer.TrueFalse trueFalse) {
        correctAnswer = trueFalse.correct();
      } else if (question.answer() instanceof QuestionAnswer.SingleWord word) {
        expectedAnswer = word.key();
      } else if (question.answer() instanceof QuestionAnswer.Essay essay) {
        expectedAnswer = essay.expectedAnswer();
      }
      StructuredView structured = StructuredView.of(question.answer());
      return new QuestionResponse(
          question.id(),
          question.position(),
          question.type(),
          question.difficulty(),
          question.statement(),
          options,
          correctOptionIndex,
          correctOptionIndexes,
          correctAnswer,
          expectedAnswer,
          structured.pairs(),
          structured.orderedItems(),
          structured.text(),
          structured.gaps(),
          structured.expectedValue(),
          structured.tolerance(),
          structured.blanks(),
          question.reviewStatus(),
          question.edited(),
          question.regenerationsUsed(),
          question.regenerationsLeft(),
          question.failed(),
          question.failureReasons(),
          SourceResponse.of(question));
    }
  }

  // Campos de los tipos estructurados; los demás tipos los dejan nulos.
  private record StructuredView(
      List<PairBody> pairs,
      List<String> orderedItems,
      String text,
      List<GapBody> gaps,
      BigDecimal expectedValue,
      BigDecimal tolerance,
      List<BlankBody> blanks) {

    /** Vista de los tipos sin campos estructurados. */
    private static final StructuredView EMPTY =
        new StructuredView(null, null, null, null, null, null, null);

    static StructuredView of(QuestionAnswer answer) {
      return switch (answer) {
        case QuestionAnswer.Matching matching ->
            new StructuredView(
                matching.pairs().stream().map(PairBody::of).toList(), null, null, null, null, null, null);
        case QuestionAnswer.Ordering ordering ->
            new StructuredView(null, ordering.orderedItems(), null, null, null, null, null);
        case QuestionAnswer.MissingWord missing ->
            new StructuredView(
                null, null, missing.text(), missing.gaps().stream().map(GapBody::of).toList(),
                null, null, null);
        case QuestionAnswer.Numeric numeric ->
            new StructuredView(
                null, null, null, null, numeric.expectedValue(), numeric.tolerance(), null);
        case QuestionAnswer.Cloze cloze ->
            new StructuredView(
                null, null, cloze.text(), null, null, null,
                cloze.blanks().stream().map(BlankBody::of).toList());
        case null, default -> EMPTY;
      };
    }
  }

  // Fragmento fuente de la pregunta, en snake_case (ver DraftQuestion.source).
  public record SourceResponse(
      @JsonProperty("document_id") UUID documentId,
      @JsonProperty("document_name") String documentName,
      @JsonProperty("page_number") int pageNumber,
      String text,
      @JsonProperty("instruction_suspect") boolean instructionSuspect) {

    static SourceResponse of(ReviewedQuestion question) {
      var source = question.source();
      return new SourceResponse(
          source.documentId(),
          source.documentName(),
          source.pageNumber(),
          source.text(),
          TEXT_SCREEN.hasEmbeddedInstructions(source.text()));
    }
  }
}
