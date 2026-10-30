package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagUnitOrderQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TutorRagContextPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.RagQueryService;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportAssessment;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicyPort;
import java.util.Comparator;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;

/** {@link TutorRagContextPort} sobre la recuperación por cohorte que ya existe
 * ({@link RagQueryService}) y la política de respaldo editable por ADMIN: el
 * tutor y el chat RAG deciden igual cuándo el material alcanza (#3961). */
@Service
public class TutorRagContextService implements TutorRagContextPort {

  /** Logger de la clase. */
  private static final Logger LOG = LoggerFactory.getLogger(TutorRagContextService.class);

  /** Recuperación aislada por cohorte, sin el umbral propio del agente. */
  private final RagQueryService ragQuery;

  /** Política de respaldo vigente. */
  private final SupportPolicyPort supportPolicies;

  /** Consulta de orden de unidad por sección de curso (HU 11990). Puede ser null. */
  private final RagUnitOrderQueryPort unitOrders;

  /** Si el tutor acota el material por unidad (HU 11990). Apagado: ignora la sección. */
  private final boolean unitScopeEnabled;

  /** @param ragQueryParam recuperación aislada por cohorte
   * @param supportPoliciesParam política de respaldo vigente
   * @param unitOrdersParam consulta de orden de unidad por sección; null deja
   *     la búsqueda sin tope de unidad
   * @param unitScopeEnabledParam {@code llm.rag.unit-scope.enabled}; apagado por
   *     defecto hasta que Cursos y Desafío práctico envíen los datos */
  @Autowired
  public TutorRagContextService(
      RagQueryService ragQueryParam,
      SupportPolicyPort supportPoliciesParam,
      @Nullable RagUnitOrderQueryPort unitOrdersParam,
      @Value("${llm.rag.unit-scope.enabled:false}") boolean unitScopeEnabledParam) {
    this.ragQuery = ragQueryParam;
    this.supportPolicies = supportPoliciesParam;
    this.unitOrders = unitOrdersParam;
    this.unitScopeEnabled = unitScopeEnabledParam;
  }

  /** Sin alcance por unidad.
   * @param ragQueryParam recuperación aislada por cohorte
   * @param supportPoliciesParam política de respaldo vigente */
  public TutorRagContextService(
      RagQueryService ragQueryParam, SupportPolicyPort supportPoliciesParam) {
    this(ragQueryParam, supportPoliciesParam, null, false);
  }

  /** Recupera el contexto de la cohorte y lo evalúa contra la política de
   * respaldo vigente; si no alcanza, devuelve contexto vacío con la abstención.
   *
   * @param courseCohortId cohorte cuyo material se consulta
   * @param question pregunta del alumno
   * @return evidencia y citas, o la evaluación de respaldo insuficiente */
  @Override
  public RagContext contextFor(UUID courseCohortId, String question) {
    return contextFor(courseCohortId, question, null);
  }

  /** Recupera el contexto solo de los documentos permitidos de la cohorte.
   *
   * @param courseCohortId cohorte cuyo material se consulta
   * @param question pregunta del alumno
   * @param allowedDocuments documentos permitidos, o {@code null} para todos
   * @return evidencia y citas, o la evaluación de respaldo insuficiente */
  @Override
  public RagContext contextFor(UUID courseCohortId, String question, Set<UUID> allowedDocuments) {
    SupportPolicy policy = supportPolicies.current();
    RagQueryService.Ranked retrieved =
        ragQuery.rankedCohortContextWithNearby(
            courseCohortId, question, policy, supportPolicies.excludeSuspectChunks(),
            allowedDocuments);
    return buildContext(policy, retrieved);
  }

  /** Variante con sección del desafío para acotar el material por unidad (HU 11990).
   *
   * @param courseCohortId cohorte del alumno (partición obligatoria)
   * @param courseSectionId sección del desafío cuyo orden de unidad se resuelve
   * @param question pregunta o mensaje del alumno
   * @return el contexto recuperado */
  @Override
  public RagContext contextFor(UUID courseCohortId, UUID courseSectionId, String question) {
    OptionalInt order = unitScopeEnabled && courseSectionId != null && unitOrders != null
        ? resolveUnitOrder(courseCohortId, courseSectionId)
        : OptionalInt.empty();
    if (order.isEmpty()) {
      // Mismo camino que sin sección, para que no se separen con el tiempo.
      return contextFor(courseCohortId, question);
    }
    SupportPolicy policy = supportPolicies.current();
    RagQueryService.Ranked retrieved =
        ragQuery.rankedCohortContextUpToUnitWithNearby(
            courseCohortId, question, policy, supportPolicies.excludeSuspectChunks(),
            order.getAsInt());
    return buildContext(policy, retrieved);
  }

  private OptionalInt resolveUnitOrder(UUID cohort, UUID courseSectionId) {
    OptionalInt order;
    try {
      order = unitOrders.findUnitOrder(cohort, courseSectionId);
    } catch (RuntimeException e) {
      LOG.warn(
          "No se pudo resolver el orden de unidad para la cohorte '{}': {}",
          cohort,
          e.getClass().getSimpleName());
      return OptionalInt.empty();
    }
    if (order.isEmpty()) {
      LOG.debug(
          "Sección '{}' sin orden de unidad conocido para la cohorte '{}'",
          courseSectionId,
          cohort);
    }
    return order;
  }

  private static RagContext buildContext(SupportPolicy policy, RagQueryService.Ranked retrieved) {
    SupportAssessment support = policy.evaluate(retrieved.selected());
    boolean materialFound =
        !retrieved.selected().isEmpty() || !retrieved.belowThreshold().isEmpty();
    return switch (support) {
      case SupportAssessment.Supported supported ->
          new RagContext(supported.evidence(), citations(supported.evidence()), support, true);
      case SupportAssessment.InsufficientSupport insufficient ->
          new RagContext(List.of(), List.of(), insufficient, materialFound, byScore(retrieved));
    };
  }

  // Lo recuperado sin respaldo, incluido lo que no llegó al umbral, de mayor a
  // menor puntaje (sin NaN), para que el agente sepa de qué trata el curso.
  private static List<DocumentChunk> byScore(RagQueryService.Ranked retrieved) {
    return Stream.concat(
            retrieved.selected().stream(), retrieved.belowThreshold().stream())
        .filter(chunk -> !Double.isNaN(chunk.similarityScore()))
        .sorted(Comparator.comparingDouble(DocumentChunk::similarityScore).reversed())
        .toList();
  }

  private static List<Citation> citations(List<DocumentChunk> evidence) {
    return evidence.stream()
        .map(
            chunk ->
                new Citation(
                    chunk.documentId(),
                    chunk.documentName(),
                    chunk.pageNumber(),
                    chunk.chunkIndex(),
                    chunk.similarityScore()))
        .toList();
  }
}
