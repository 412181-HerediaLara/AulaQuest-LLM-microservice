package ar.edu.utn.frc.tup.piv.llm.application.service.generator;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GenerationDraftStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GeneratorMaterialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ReviewEvent;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ChoiceConfig;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DocumentRange;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DraftNotEditableException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DraftNotReadyException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DraftRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DraftStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DraftVersionInReviewException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ExamPlan;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ExamPlanner;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratedQuestion;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.InvalidGenerationRequestException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.NoApprovedQuestionsException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.MaterialDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.MaterialScope;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.PlanSlot;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionAnswer;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionAssignment;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionEdit;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionType;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.RegenerationLimit;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.RegenerationLimitReachedException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewAction;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewedQuestion;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.TypeDistribution;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Casos de uso de la revisión de un borrador (EP-11·H03): consulta, edición
 * manual, dictamen y regeneración de una pregunta. Toda acción bloquea la
 * versión con {@code FOR UPDATE}, valida el estado y persiste solo la pregunta
 * afectada: las demás quedan idénticas. La autorización de docente del
 * curso-cohorte la resuelve el borde antes de entrar acá.
 */
@Service
@GenerationJobsEnabled
public class DraftReviewService {

  /** Mensaje único para un borrador inexistente o no visible. */
  public static final String NOT_FOUND_MESSAGE = "El borrador de preguntas no existe";

  /** Serializador de los estados antes/después de los eventos de revisión. */
  private static final ObjectMapper JSON = new ObjectMapper();

  /** Persistencia del borrador. */
  private final GenerationDraftStore drafts;
  /** Lector y validador del JSON de la edición. */
  private final QuestionJsonReader reader;
  /** Generación de preguntas para regenerar; ausente con el productor simulado. */
  private final ObjectProvider<QuestionGenerationService> generation;
  /** Material del curso-cohorte, para detectar fuentes retiradas al aprobar. */
  private final ObjectProvider<GeneratorMaterialPort> material;
  /** Reloj del servicio, para la fecha de aprobación y versiones. */
  private final Clock clock;
  /** Métrica de decisiones de revisión (aprobadas y descartadas). */
  private final GeneratorReviewMetrics metrics;
  /** Transacciones cortas de la regeneración: el modelo no corre con el lock. */
  private final TransactionOperations transactions;

  // Constructor de paquete: lo usan Spring y los tests del paquete.
  DraftReviewService(
      GenerationDraftStore draftsParam,
      QuestionJsonReader readerParam,
      ObjectProvider<QuestionGenerationService> generationParam,
      ObjectProvider<GeneratorMaterialPort> materialParam,
      Clock clockParam,
      GeneratorReviewMetrics metricsParam,
      TransactionOperations transactionsParam) {
    this.transactions = transactionsParam;
    this.drafts = draftsParam;
    this.reader = readerParam;
    this.generation = generationParam;
    this.material = materialParam;
    this.clock = clockParam;
    this.metrics = metricsParam;
  }

  // Campos editables de una pregunta tal como llegan en snake_case.
  /** @param statement nuevo enunciado
   * @param options opciones de una pregunta de opción múltiple
   * @param correctOptionIndex índice de la opción correcta
   * @param correctAnswer respuesta de verdadero o falso
   * @param expectedAnswer respuesta de una palabra o guía de desarrollo
   * @param structured campos de emparejar, ordenar y completar */
  public record EditCommand(
      String statement,
      List<String> options,
      Integer correctOptionIndex,
      Boolean correctAnswer,
      String expectedAnswer,
      StructuredEdit structured) {

    /** Edición de los cuatro tipos originales, sin campos estructurados.
     * @param statementParam nuevo enunciado
     * @param optionsParam opciones de una pregunta de opción múltiple
     * @param correctOptionIndexParam índice de la opción correcta
     * @param correctAnswerParam respuesta de verdadero o falso
     * @param expectedAnswerParam respuesta de una palabra o guía de desarrollo */
    public EditCommand(
        String statementParam,
        List<String> optionsParam,
        Integer correctOptionIndexParam,
        Boolean correctAnswerParam,
        String expectedAnswerParam) {
      this(
          statementParam,
          optionsParam,
          correctOptionIndexParam,
          correctAnswerParam,
          expectedAnswerParam,
          StructuredEdit.NONE);
    }
  }

  // Campos de los tipos estructurados y las correctas de una múltiple.
  public record StructuredEdit(
      List<QuestionAnswer.Pair> pairs,
      List<String> orderedItems,
      String text,
      List<QuestionAnswer.Gap> gaps,
      NumericEdit numeric,
      List<BlankEdit> blanks,
      List<Integer> correctOptionIndexes) {

    /** Sin campos estructurados. */
    public static final StructuredEdit NONE = new StructuredEdit(null, null, null, null);

    // Sin varias correctas; lo usan los tests del paquete y el valor vacío.
    StructuredEdit(
        List<QuestionAnswer.Pair> pairsParam,
        List<String> orderedItemsParam,
        String textParam,
        List<QuestionAnswer.Gap> gapsParam,
        NumericEdit numericParam,
        List<BlankEdit> blanksParam) {
      this(pairsParam, orderedItemsParam, textParam, gapsParam, numericParam, blanksParam, null);
    }

    /** Edición de emparejar, ordenar y completar, sin numérica ni Cloze.
     * @param pairsParam pares de emparejar
     * @param orderedItemsParam elementos de ordenar
     * @param textParam texto de completar
     * @param gapsParam huecos de completar */
    public StructuredEdit(
        List<QuestionAnswer.Pair> pairsParam,
        List<String> orderedItemsParam,
        String textParam,
        List<QuestionAnswer.Gap> gapsParam) {
      this(pairsParam, orderedItemsParam, textParam, gapsParam, null, null);
    }
  }

  /** Valor y margen de una numérica; los nulos los rechaza el lector.
   * @param expectedValue valor esperado
   * @param tolerance margen aceptado */
  public record NumericEdit(BigDecimal expectedValue, BigDecimal tolerance) {

    // Mismas claves que pide el prompt; un nulo viaja como null.
    void putInto(Map<String, Object> model) {
      model.put("expectedValue", expectedValue);
      model.put("tolerance", tolerance);
    }
  }

  /** @param type tipo del hueco, en texto: uno inválido responde 400
   * @param points puntaje del hueco
   * @param options opciones, si es de opción múltiple
   * @param correctOptionIndex opción correcta, si es de opción múltiple
   * @param expectedAnswer palabra, si es de una palabra
   * @param numeric valor y margen, si es numérico */
  public record BlankEdit(
      String type,
      BigDecimal points,
      List<String> options,
      Integer correctOptionIndex,
      String expectedAnswer,
      NumericEdit numeric) {

    // El hueco con las claves que pide el prompt; el lector valida según el
    // tipo.
    Map<String, Object> model() {
      Map<String, Object> model = new LinkedHashMap<>();
      model.put("type", type);
      model.put("points", points);
      model.put("options", options);
      model.put("correctOptionIndex", correctOptionIndex);
      model.put("correctAnswer", expectedAnswer);
      (numeric == null ? new NumericEdit(null, null) : numeric).putInto(model);
      return model;
    }
  }

  /**
   * Devuelve la última versión del borrador o la pedida.
   *
   * @param courseCohortId curso-cohorte
   * @param generationRequestId pedido de generación
   * @param version versión pedida, {@code null} para la última
   * @return el borrador con sus preguntas
   */
  @Transactional(readOnly = true)
  public ReviewDraft getDraft(UUID courseCohortId, UUID generationRequestId, Integer version) {
    GenerationStatus status =
        drafts
            .requestStatus(courseCohortId, generationRequestId)
            .orElseThrow(() -> new ResourceNotFoundException(NOT_FOUND_MESSAGE));
    if (status != GenerationStatus.READY) {
      throw new DraftNotReadyException();
    }
    return findVersion(courseCohortId, generationRequestId, version);
  }

  /** @param courseCohortId curso-cohorte
   * @param generationRequestId pedido de generación
   * @param questionId pregunta a editar
   * @param command nuevo contenido
   * @param actor docente que edita
   * @return la pregunta editada; vuelve a PENDING */
  @Transactional
  public ReviewedQuestion editQuestion(
      UUID courseCohortId,
      UUID generationRequestId,
      UUID questionId,
      EditCommand command,
      CallerIdentity actor) {
    return traced(
        actor,
        () -> {
          ReviewDraft draft = lockLatest(courseCohortId, generationRequestId);
          draft.ensureEditable();
          ReviewedQuestion current = requireQuestion(draft, questionId);
          GeneratedQuestion generated =
              readEdition(
                  current, command, distributionOf(courseCohortId, generationRequestId, current));
          ReviewDraft updated =
              draft.editQuestion(
                  questionId, new QuestionEdit(generated.statement(), generated.answer()));
          ReviewedQuestion after = persist(courseCohortId, draft, updated, questionId);
          recordEvent(
              draft,
              questionId,
              ReviewAction.EDITED,
              questionState(current),
              questionState(after),
              actor);
          return after;
        });
  }

  /** @param courseCohortId curso-cohorte
   * @param generationRequestId pedido de generación
   * @param questionId pregunta a marcar
   * @param status nuevo estado de revisión
   * @param actor docente que marca
   * @return la pregunta actualizada */
  @Transactional
  public ReviewedQuestion reviewQuestion(
      UUID courseCohortId,
      UUID generationRequestId,
      UUID questionId,
      ReviewStatus status,
      CallerIdentity actor) {
    if (status == null) {
      throw new InvalidGenerationRequestException(List.of("review_status es obligatorio"));
    }
    return traced(
        actor,
        () -> {
          ReviewDraft draft = lockLatest(courseCohortId, generationRequestId);
          draft.ensureEditable();
          ReviewedQuestion current = requireQuestion(draft, questionId);
          if (status == ReviewStatus.APPROVED && current.failed()) {
            throw new InvalidGenerationRequestException(
                List.of("No se puede aprobar una pregunta que falló en su generación"));
          }
          ReviewDraft updated = draft.reviewQuestion(questionId, status);
          ReviewedQuestion after = persist(courseCohortId, draft, updated, questionId);
          recordEvent(
              draft,
              questionId,
              actionOf(status),
              questionState(current),
              questionState(after),
              actor);
          metrics.recordDecision(status);
          return after;
        });
  }

  // Una regeneración fallida consume un intento y deja la pregunta como estaba;
  // un fallo del proveedor o del cupo no consume nada. El modelo se llama sin
  // transacción ni lock: se valida y se lee la pregunta en una transacción
  // corta,
  // y se vuelve a bloquear para persistir, verificando que nadie la cambió.
  /** @param courseCohortId curso-cohorte
   * @param generationRequestId pedido de generación
   * @param questionId pregunta a regenerar
   * @param actor docente que regenera
   * @return la pregunta regenerada sobre su mismo fragmento */
  public ReviewedQuestion regenerateQuestion(
      UUID courseCohortId,
      UUID generationRequestId,
      UUID questionId,
      CallerIdentity actor) {
    return traced(
        actor,
        () -> {
          RegenerationSnapshot snapshot =
              transactions.execute(
                  status -> {
                    ReviewDraft draft = lockLatest(courseCohortId, generationRequestId);
                    draft.ensureEditable();
                    ReviewedQuestion found = requireQuestion(draft, questionId);
                    if (!RegenerationLimit.of(found.regenerationsUsed()).canRegenerate()) {
                      throw new RegenerationLimitReachedException(
                          RegenerationLimit.MAX_REGENERATIONS);
                    }
                    return new RegenerationSnapshot(
                        found,
                        drafts
                            .regenerationContext(courseCohortId, generationRequestId)
                            .orElse(new GenerationDraftStore.RegenerationContext(null, null)));
                  });
          ReviewedQuestion current = snapshot.question();
          QuestionDraft result =
              AiCallScope.with(
                  new AiCallAttribution(
                      AiCallDomain.GENERATOR, courseCohortId, actor.delegatedUserId()),
                  () ->
                      regenerator()
                          .regenerate(
                              assignmentOf(current, snapshot.context()),
                              regenerationRequest(courseCohortId, current, snapshot.context())));
          return transactions.execute(
              status ->
                  persistRegeneration(
                      courseCohortId, generationRequestId, current, result, actor));
        });
  }

  private ReviewedQuestion persistRegeneration(
      UUID courseCohortId,
      UUID generationRequestId,
      ReviewedQuestion read,
      QuestionDraft result,
      CallerIdentity actor) {
    ReviewDraft draft = lockLatest(courseCohortId, generationRequestId);
    draft.ensureEditable();
    ReviewedQuestion current = requireQuestion(draft, read.id());
    if (!current.equals(read)) {
      throw new DraftNotEditableException(
          "La pregunta cambió mientras se regeneraba; volvé a intentarlo");
    }
    UUID questionId = read.id();
    ReviewDraft updated =
        result.failed()
            ? draft.recordFailedRegeneration(questionId, result.failureReasons())
            : draft.regenerateQuestion(questionId, result.question());
    ReviewedQuestion after = persist(courseCohortId, draft, updated, questionId);
    recordEvent(
        draft,
        questionId,
        ReviewAction.REGENERATED,
        questionState(current),
        questionState(after),
        actor);
    return after;
  }

  /** @param courseCohortId curso-cohorte
   * @param generationRequestId pedido de generación
   * @param acknowledgeRetiredSources aprueba aunque haya fuentes retiradas
   * @param actor docente que aprueba
   * @return el borrador aprobado con sus conteos */
  @Transactional
  public ReviewDraft approve(
      UUID courseCohortId,
      UUID generationRequestId,
      boolean acknowledgeRetiredSources,
      CallerIdentity actor) {
    return traced(
        actor,
        () -> {
          ReviewDraft draft = lockLatest(courseCohortId, generationRequestId);
          draft.ensureEditable();
          Instant now = clock.instant();
          ReviewDraft approved =
              approveDraft(draft, actor, now, courseCohortId, acknowledgeRetiredSources);
          var approval =
              new GenerationDraftStore.DraftApproval(
                  actor.delegatedUserId(), now, approved.approvedCount(), approved.discardedCount());
          if (!drafts.markApproved(courseCohortId, draft.id(), approval)) {
            throw new ResourceNotFoundException(NOT_FOUND_MESSAGE);
          }
          recordEvent(
              draft,
              null,
              ReviewAction.SET_APPROVED,
              draftState(draft),
              approvalState(approved, acknowledgeRetiredSources),
              actor);
          return approved;
        });
  }

  /** @param courseCohortId curso-cohorte
   * @param generationRequestId pedido de generación
   * @param actor docente que abre la versión
   * @return la nueva versión en revisión, con las preguntas de la aprobada */
  @Transactional
  public ReviewDraft createVersion(
      UUID courseCohortId, UUID generationRequestId, CallerIdentity actor) {
    return traced(
        actor,
        () -> {
          ReviewDraft latest = lockLatest(courseCohortId, generationRequestId);
          if (latest.status() == DraftStatus.IN_REVIEW) {
            throw new DraftVersionInReviewException();
          }
          ReviewDraft next =
              latest.createNextVersion(
                  UUID.randomUUID(), actor.delegatedUserId(), clock.instant());
          ReviewDraft created = drafts.createNextVersion(next);
          recordEvent(
              latest,
              null,
              ReviewAction.VERSION_CREATED,
              draftState(latest),
              draftState(created),
              actor);
          return created;
        });
  }

  // El dominio no conoce el catálogo de errores: acá se traduce su rechazo.
  private ReviewDraft approveDraft(
      ReviewDraft draft, CallerIdentity actor, Instant now, UUID courseCohortId,
      boolean acknowledgeRetiredSources) {
    try {
      return draft.approve(
          actor.delegatedUserId(),
          now,
          activeDocuments(courseCohortId, draft).orElse(null),
          acknowledgeRetiredSources);
    } catch (NoApprovedQuestionsException none) {
      throw new CodedException(
          CatalogCodes.LLM_DRAFT_NO_APPROVED_QUESTIONS, none.getMessage(), none);
    }
  }

  // Sin GeneratorMaterialPort (productor simulado) se aprueba sin chequear
  // fuentes retiradas.
  private Optional<Set<UUID>> activeDocuments(UUID courseCohortId, ReviewDraft draft) {
    GeneratorMaterialPort port = material.getIfAvailable();
    if (port == null) {
      return Optional.empty();
    }
    Set<UUID> requested =
        draft.questions().stream()
            .map(question -> question.source().documentId())
            .collect(Collectors.toSet());
    return Optional.of(
        port.activeDocuments(courseCohortId, requested).stream()
            .map(MaterialDocument::id)
            .collect(Collectors.toSet()));
  }

  private ReviewDraft findVersion(
      UUID courseCohortId, UUID generationRequestId, Integer version) {
    var found =
        version == null
            ? drafts.findLatest(courseCohortId, generationRequestId)
            : drafts.findByVersion(courseCohortId, generationRequestId, version);
    return found.orElseThrow(() -> new ResourceNotFoundException(NOT_FOUND_MESSAGE));
  }

  private ReviewDraft lockLatest(UUID courseCohortId, UUID generationRequestId) {
    return drafts
        .lockLatestForUpdate(courseCohortId, generationRequestId)
        .orElseThrow(() -> new ResourceNotFoundException(NOT_FOUND_MESSAGE));
  }

  private static ReviewedQuestion requireQuestion(ReviewDraft draft, UUID questionId) {
    try {
      return draft.question(questionId);
    } catch (NoSuchElementException e) {
      ResourceNotFoundException notFound = new ResourceNotFoundException(NOT_FOUND_MESSAGE);
      notFound.initCause(e);
      throw notFound;
    }
  }

  private ReviewedQuestion persist(
      UUID courseCohortId, ReviewDraft draft, ReviewDraft updated, UUID questionId) {
    ReviewedQuestion question = updated.question(questionId);
    if (!drafts.updateQuestion(courseCohortId, draft.id(), question)) {
      throw new ResourceNotFoundException(NOT_FOUND_MESSAGE);
    }
    return question;
  }

  // Solo la opción múltiple depende de la forma pedida.
  private List<TypeDistribution> distributionOf(
      UUID courseCohortId, UUID generationRequestId, ReviewedQuestion question) {
    if (question.type() != QuestionType.MULTIPLE_CHOICE) {
      return List.of();
    }
    return drafts
        .regenerationContext(courseCohortId, generationRequestId)
        .map(GenerationDraftStore.RegenerationContext::distribution)
        .orElse(List.of());
  }

  private GeneratedQuestion readEdition(
      ReviewedQuestion current, EditCommand command, List<TypeDistribution> distribution) {
    String json = editionJson(current.type(), command);
    return reader.readEdition(json, slotOf(current, distribution), current.source());
  }

  private String editionJson(QuestionType type, EditCommand command) {
    Map<String, Object> model = new LinkedHashMap<>();
    model.put("type", type.name());
    model.put("statement", command.statement());
    switch (type) {
      case MULTIPLE_CHOICE -> {
        model.put("options", command.options());
        model.put("correctOptionIndex", command.correctOptionIndex());
        model.put("correctOptionIndexes", structured(command).correctOptionIndexes());
      }
      case TRUE_FALSE -> model.put("correctAnswer", command.correctAnswer());
      case SHORT_ANSWER -> model.put("correctAnswer", command.expectedAnswer());
      case OPEN_ANSWER -> model.put("expectedAnswer", command.expectedAnswer());
      case MATCHING -> model.put("pairs", pairsModel(structured(command).pairs()));
      case ORDERING -> model.put("orderedItems", structured(command).orderedItems());
      case MISSING_WORD -> {
        model.put("text", structured(command).text());
        model.put("gaps", gapsModel(structured(command).gaps()));
      }
      case NUMERIC -> {
        NumericEdit numeric = structured(command).numeric();
        (numeric == null ? new NumericEdit(null, null) : numeric).putInto(model);
      }
      case CLOZE -> {
        model.put("text", structured(command).text());
        model.put("blanks", blanksModel(structured(command).blanks()));
      }
      default -> throw new IllegalStateException("Tipo de pregunta desconocido: " + type);
    }
    try {
      return JSON.writeValueAsString(model);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("No se pudo armar el JSON de la edición", e);
    }
  }

  // Sin pares la lista queda vacía y el lector la rechaza.
  private static List<Map<String, String>> pairsModel(List<QuestionAnswer.Pair> pairs) {
    if (pairs == null) {
      return List.of();
    }
    return pairs.stream()
        .map(pair -> Map.of("left", nullToEmpty(pair.left()), "right", nullToEmpty(pair.right())))
        .toList();
  }

  private static List<Map<String, Object>> gapsModel(List<QuestionAnswer.Gap> gaps) {
    if (gaps == null) {
      return List.of();
    }
    return gaps.stream()
        .map(gap -> Map.<String, Object>of("options", gap.options(), "correctIndex", gap.correctIndex()))
        .toList();
  }

  // Un hueco nulo queda vacío y el lector lo rechaza por su tipo.
  private static List<Map<String, Object>> blanksModel(List<BlankEdit> blanks) {
    if (blanks == null) {
      return List.of();
    }
    return blanks.stream()
        .map(blank -> blank == null ? Map.<String, Object>of() : blank.model())
        .toList();
  }

  private static StructuredEdit structured(EditCommand command) {
    return command.structured() == null ? StructuredEdit.NONE : command.structured();
  }

  private static String nullToEmpty(String value) {
    return value == null ? "" : value;
  }

  private static QuestionAssignment assignmentOf(
      ReviewedQuestion question, GenerationDraftStore.RegenerationContext context) {
    return new QuestionAssignment(slotOf(question, context.distribution()), question.source());
  }

  // Una pregunta conserva la forma que le pidió su pedido, si le pidió alguna.
  private static PlanSlot slotOf(ReviewedQuestion question, List<TypeDistribution> distribution) {
    List<PlanSlot> slots = ExamPlanner.exactSlots(distribution);
    int index = question.position() - 1;
    ChoiceConfig choice =
        index >= 0 && index < slots.size() && slots.get(index).type() == question.type()
            ? slots.get(index).choice()
            : null;
    return new PlanSlot(question.type(), question.difficulty(), choice);
  }

  // Regenera sobre el mismo fragmento, con el tema y las indicaciones que el
  // docente dio al pedir la generación.
  private static DraftRequest regenerationRequest(
      UUID courseCohortId,
      ReviewedQuestion question,
      GenerationDraftStore.RegenerationContext context) {
    PlanSlot slot = slotOf(question, context.distribution());
    MaterialScope scope =
        new MaterialScope(
            List.of(new DocumentRange(question.source().documentId(), null, null)),
            context.focusTopic());
    return new DraftRequest(
        courseCohortId, scope, new ExamPlan(List.of(slot)), 0L, context.instructions());
  }

  // Lo que se lee bajo el lock antes de llamar al modelo.
  private record RegenerationSnapshot(
      ReviewedQuestion question, GenerationDraftStore.RegenerationContext context) { }

  private QuestionGenerationService regenerator() {
    QuestionGenerationService service = generation.getIfAvailable();
    if (service == null) {
      throw new ProviderUnavailableException("El generador real no está habilitado");
    }
    return service;
  }

  private void recordEvent(
      ReviewDraft draft,
      UUID questionId,
      ReviewAction action,
      String beforeState,
      String afterState,
      CallerIdentity actor) {
    drafts.recordReviewEvent(
        new ReviewEvent(
            UUID.randomUUID(),
            draft.id(),
            questionId,
            draft.courseCohortId(),
            actor.delegatedUserId(),
            action,
            beforeState,
            afterState,
            actor.requestId(),
            actor.traceparent(),
            clock.instant()));
  }

  private static ReviewAction actionOf(ReviewStatus status) {
    return switch (status) {
      case APPROVED -> ReviewAction.APPROVED;
      case DISCARDED -> ReviewAction.DISCARDED;
      case PENDING -> ReviewAction.RESTORED;
      default -> throw new IllegalStateException("Estado de revisión desconocido: " + status);
    };
  }

  private String questionState(ReviewedQuestion question) {
    Map<String, Object> state = new LinkedHashMap<>();
    state.put("review_status", question.reviewStatus().name());
    state.put("edited", question.edited());
    state.put("regenerations_used", question.regenerationsUsed());
    state.put("statement", question.statement());
    return stateJson(state);
  }

  private String draftState(ReviewDraft draft) {
    Map<String, Object> state = new LinkedHashMap<>();
    state.put("status", draft.status().name());
    state.put("version", draft.version());
    state.put("approved", draft.approvedCount());
    state.put("discarded", draft.discardedCount());
    return stateJson(state);
  }

  private String approvalState(ReviewDraft draft, boolean acknowledgedRetiredSources) {
    Map<String, Object> state = new LinkedHashMap<>();
    state.put("status", draft.status().name());
    state.put("version", draft.version());
    state.put("approved", draft.approvedCount());
    state.put("discarded", draft.discardedCount());
    state.put("retired_sources_acknowledged", acknowledgedRetiredSources);
    return stateJson(state);
  }

  private String stateJson(Object value) {
    try {
      return JSON.writeValueAsString(value);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("No se pudo serializar el estado del evento", e);
    }
  }

  private static <T> T traced(CallerIdentity actor, Supplier<T> action) {
    String previousRequestId = MDC.get(TraceContext.REQUEST_ID_MDC_KEY);
    String previousTraceparent = MDC.get(TraceContext.TRACEPARENT_MDC_KEY);
    if (actor != null && actor.requestId() != null) {
      MDC.put(TraceContext.REQUEST_ID_MDC_KEY, actor.requestId());
    }
    if (actor != null && actor.traceparent() != null) {
      MDC.put(TraceContext.TRACEPARENT_MDC_KEY, actor.traceparent());
    }
    try {
      return action.get();
    } finally {
      restore(TraceContext.REQUEST_ID_MDC_KEY, previousRequestId);
      restore(TraceContext.TRACEPARENT_MDC_KEY, previousTraceparent);
    }
  }

  private static void restore(String key, String previousValue) {
    if (previousValue == null) {
      MDC.remove(key);
    } else {
      MDC.put(key, previousValue);
    }
  }
}
