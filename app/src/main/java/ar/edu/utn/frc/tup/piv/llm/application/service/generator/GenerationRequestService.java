package ar.edu.utn.frc.tup.piv.llm.application.service.generator;

import ar.edu.utn.frc.tup.piv.llm.application.exception.IdempotencyKeyReusedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GenerationRequestStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GeneratorMaterialPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.QuotaExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DailyQuota;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.Difficulty;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DocumentRange;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DraftSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationKind;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationRequestValidator;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationSpec;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.InvalidGenerationRequestException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.MaterialDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.MaterialScope;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.PlanRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionType;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.TypeDistribution;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.random.RandomGenerator;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Pedir una generación y consultar su estado. Solo valida y encola: la
 * generación la hace el trabajo, fuera de cualquier request. La autorización
 * del docente sobre el curso-cohorte se resuelve antes, en el borde.
 */
@Service
@GenerationJobsEnabled
public class GenerationRequestService {

  /** Logger del servicio. */
  private static final Logger LOG = LoggerFactory.getLogger(GenerationRequestService.class);

  /** Persistencia de pedidos. */
  private final GenerationRequestStore store;
  /** Lectura del material del curso-cohorte. */
  private final GeneratorMaterialPort material;
  /** Validador del pedido. */
  private final GenerationRequestValidator validator;
  /** Fuente de las semillas del sorteo de fragmentos. */
  private final RandomGenerator seeds;
  /** Cupo diario de pedidos por docente y curso-cohorte. */
  private final DailyQuota quota;
  /** Reloj, para el día del cupo. */
  private final Clock clock;
  /** Métricas de pedidos rechazados por motivo. */
  private final GeneratorRequestMetrics metrics;

  // Constructor de paquete: lo usan Spring y los tests del paquete.
  GenerationRequestService(
      GenerationRequestStore storeParam,
      GeneratorMaterialPort materialParam,
      GenerationRequestValidator validatorParam,
      RandomGenerator seedsParam,
      DailyQuota quotaParam,
      Clock clockParam,
      GeneratorRequestMetrics metricsParam) {
    this.store = storeParam;
    this.material = materialParam;
    this.validator = validatorParam;
    this.seeds = seedsParam;
    this.quota = quotaParam;
    this.clock = clockParam;
    this.metrics = metricsParam;
  }

  // Datos del pedido tal como llegan.
  public record Command(
      GenerationKind kind,
      Integer totalQuestions,
      Map<QuestionType, Integer> typePercent,
      Map<Difficulty, Integer> difficultyPercent,
      List<DocumentRange> documents,
      String focusTopic,
      String instructions,
      List<TypeDistribution> distribution) {

    // Pedido por porcentajes, sin distribución: lo usan los tests del paquete.
    Command(
        GenerationKind kindParam,
        Integer totalParam,
        Map<QuestionType, Integer> typePercentParam,
        Map<Difficulty, Integer> difficultyPercentParam,
        List<DocumentRange> documentsParam,
        String focusTopicParam,
        String instructionsParam) {
      this(
          kindParam, totalParam, typePercentParam, difficultyPercentParam, documentsParam,
          focusTopicParam, instructionsParam, List.of());
    }
  }

  /**
   * Resultado de pedir.
   *
   * @param request el pedido aceptado, nuevo o el ya existente
   * @param created verdadero si se creó ahora, falso si era un pedido repetido
   */
  public record Accepted(GenerationRequest request, boolean created) { }

  /**
   * Acepta el pedido, o devuelve el ya creado si repite la clave.
   * @param courseCohortId curso-cohorte ya autorizado
   * @param command datos del pedido
   * @param idempotencyKey clave de idempotencia del docente
   * @param actor docente que pide
   * @return el pedido y si se creó ahora
   */
  @Transactional
  public Accepted request(
      UUID courseCohortId, Command command, UUID idempotencyKey, CallerIdentity actor) {
    GenerationSpec spec = validatedOrRejected(courseCohortId, command, actor);
    String hash = spec.fingerprint();
    UUID teacher = actor.delegatedUserId();
    store.lockOwner(courseCohortId, teacher);
    var existing = store.findByKey(courseCohortId, teacher, idempotencyKey);
    if (existing.isPresent()) {
      return replay(existing.get(), spec);
    }
    checkMaterialOrRejected(courseCohortId, spec.scope(), actor);
    checkQuota(courseCohortId, teacher);
    var saved =
        store.saveIfAbsent(
            new GenerationRequestStore.NewRequest(
                courseCohortId,
                teacher,
                idempotencyKey,
                spec,
                hash,
                new GenerationRequest.Trace(actor.requestId(), actor.traceparent())));
    return saved.created() ? new Accepted(saved.request(), true) : replay(saved, spec);
  }

  // Valida el pedido y, si lo rechaza, registra el motivo sin exponer el texto.
  private GenerationSpec validatedOrRejected(
      UUID courseCohortId, Command command, CallerIdentity actor) {
    try {
      return validated(command);
    } catch (InvalidGenerationRequestException e) {
      recordRejection(courseCohortId, actor, e);
      throw e;
    }
  }

  // Chequea el material y, si lo rechaza, registra el motivo.
  private void checkMaterialOrRejected(
      UUID courseCohortId, MaterialScope scope, CallerIdentity actor) {
    try {
      checkMaterial(courseCohortId, scope);
    } catch (InvalidGenerationRequestException e) {
      recordRejection(courseCohortId, actor, e);
      throw e;
    }
  }

  // Log y métrica del rechazo: motivo, curso-cohorte y traza, nunca el texto.
  private void recordRejection(
      UUID courseCohortId, CallerIdentity actor, InvalidGenerationRequestException exception) {
    String reason = reasonOf(exception);
    LOG.warn(
        "Pedido de generación rechazado: motivo={} courseCohortId={} requestId={} traceparent={}",
        reason,
        courseCohortId,
        actor.requestId(),
        actor.traceparent());
    metrics.recordRejection(reason);
  }

  // El motivo es untrusted_text solo si alguna violación es de texto no
  // permitido.
  private static String reasonOf(InvalidGenerationRequestException exception) {
    List<String> violations = exception.violations();
    boolean untrusted =
        violations.contains(GenerationRequestValidator.FOCUS_TOPIC_NOT_ALLOWED)
            || violations.contains(GenerationRequestValidator.INSTRUCTIONS_NOT_ALLOWED);
    return untrusted ? GeneratorRequestMetrics.UNTRUSTED_TEXT : GeneratorRequestMetrics.VALIDATION;
  }

  /**
   * Estado de un pedido del docente; otro docente o curso es 404.
   * @param courseCohortId curso-cohorte ya autorizado
   * @param id pedido
   * @param actor docente
   * @return el pedido
   */
  @Transactional(readOnly = true)
  public GenerationRequest get(UUID courseCohortId, UUID id, CallerIdentity actor) {
    return store
        .find(courseCohortId, actor.delegatedUserId(), id)
        .orElseThrow(() -> new ResourceNotFoundException("El pedido de generación no existe"));
  }

  /**
   * Pedidos del docente en el curso-cohorte.
   *
   * @param courseCohortId curso-cohorte ya autorizado
   * @param actor docente
   * @return sus pedidos, el más nuevo primero
   */
  @Transactional(readOnly = true)
  public List<GenerationRequest> list(UUID courseCohortId, CallerIdentity actor) {
    return store.list(courseCohortId, actor.delegatedUserId());
  }

  /**
   * Última versión del borrador de los pedidos dados.
   *
   * @param courseCohortId curso-cohorte
   * @param requests pedidos ya autorizados, como los que devuelve {@link #list}
   * @return el resumen por pedido; un pedido sin borrador no aparece
   */
  public Map<UUID, DraftSummary> draftSummaries(
      UUID courseCohortId, List<GenerationRequest> requests) {
    return store.draftSummaries(
        courseCohortId, requests.stream().map(GenerationRequest::id).toList());
  }

  // Un pedido rechazado no crea fila, así que no consume cupo.
  private void checkQuota(UUID courseCohortId, UUID teacher) {
    Instant now = clock.instant();
    int used = store.countSince(courseCohortId, teacher, quota.windowStart(now));
    if (quota.isExhausted(used)) {
      long seconds = quota.secondsUntilReset(now);
      throw new QuotaExceededException(
          "generator",
          seconds,
          "Alcanzaste el cupo de " + quota.limit() + " pedidos de generación por día");
    }
  }

  // Pedidos viejos: su huella usa los nombres anteriores. Se aceptan igual,
  // para que repetir la misma clave no falle.
  private static Accepted replay(GenerationRequestStore.Saved saved, GenerationSpec spec) {
    String stored = saved.requestHash();
    if (!stored.equals(spec.fingerprint()) && !stored.equals(spec.legacyFingerprint())) {
      throw new IdempotencyKeyReusedException();
    }
    return new Accepted(saved.request(), false);
  }

  // Valida todo lo que no depende del material y junta todas las violaciones.
  private GenerationSpec validated(Command command) {
    List<String> violations = new ArrayList<>();
    if (command.kind() == null) {
      violations.add("El tipo de evaluación es obligatorio");
    }
    MaterialScope scope = new MaterialScope(command.documents(), blankToNull(command.focusTopic()));
    String instructions = blankToNull(command.instructions());
    PlanRequest plan = planOf(command, violations);
    collect(violations, () -> validator.validateScope(scope));
    collect(violations, () -> validator.validateInstructions(instructions));
    if (!violations.isEmpty()) {
      throw new InvalidGenerationRequestException(violations);
    }
    return new GenerationSpec(command.kind(), plan, scope, instructions, seeds.nextLong());
  }

  private PlanRequest planOf(Command command, List<String> violations) {
    if (command.totalQuestions() == null) {
      violations.add("La cantidad de preguntas es obligatoria");
      return null;
    }
    PlanRequest plan =
        command.distribution() == null || command.distribution().isEmpty()
            ? new PlanRequest(
                command.totalQuestions(), command.typePercent(), command.difficultyPercent())
            : PlanRequest.ofDistribution(command.totalQuestions(), command.distribution());
    collect(violations, () -> validator.validatePlan(plan));
    return plan;
  }

  // Los documentos deben ser de la cohorte, estar activos y tener el rango
  // pedido.
  private void checkMaterial(UUID courseCohortId, MaterialScope scope) {
    List<UUID> requested = scope.documents().stream().map(DocumentRange::documentId).toList();
    Map<UUID, MaterialDocument> active =
        material.activeDocuments(courseCohortId, requested).stream()
            .collect(Collectors.toMap(MaterialDocument::id, Function.identity(), (a, b) -> a));
    List<String> violations = new ArrayList<>();
    for (DocumentRange range : scope.documents()) {
      MaterialDocument document = active.get(range.documentId());
      if (document == null) {
        violations.add("El documento " + range.documentId() + " no está disponible en el curso");
      } else if (outOfPages(range, document)) {
        violations.add("El rango de páginas no existe en el documento " + document.name());
      }
    }
    if (!violations.isEmpty()) {
      throw new InvalidGenerationRequestException(violations);
    }
  }

  private static boolean outOfPages(DocumentRange range, MaterialDocument document) {
    return range.pageFrom() != null && range.pageFrom() > document.pageCount()
        || range.pageTo() != null && range.pageTo() > document.pageCount();
  }

  private static void collect(List<String> violations, Runnable check) {
    try {
      check.run();
    } catch (InvalidGenerationRequestException e) {
      violations.addAll(e.violations());
    }
  }

  private static String blankToNull(String text) {
    return text == null || text.isBlank() ? null : text.strip();
  }
}
