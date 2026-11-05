package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagErrorClassifier;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

/** Política de generación de embeddings según la modalidad de indexado
 * (LLM-EP09-H10, CA2): en modo léxico no se invoca al proveedor. Aislada en su
 * propia clase para no sumar complejidad a los casos de uso de ingesta. */
final class RagEmbeddingPolicy {

  /** Clasifica fallos de embeddings: transitorio (reindex) o permanente (job FAILED). */
  private static final RagErrorClassifier CLASSIFIER = new RagErrorClassifier();

  private RagEmbeddingPolicy() { }

  /** @param enabled si la modalidad genera embeddings
   * @param generator genera los embeddings por lotes
   * @return los embeddings, o {@code null} si no corresponde generarlos */
  static List<EmbeddingResult> whenEnabled(
      boolean enabled, Supplier<List<EmbeddingResult>> generator) {
    return enabled ? generator.get() : null;
  }

  /** Como {@link #whenEnabled}, dentro del alcance RAG del curso.
   * @param enabled si la modalidad genera embeddings
   * @param courseCohortId curso/cohorte que se atribuye a las llamadas
   * @param generator genera los embeddings por lotes
   * @return los embeddings, o {@code null} si no corresponde generarlos */
  static List<EmbeddingResult> whenEnabledForCourse(
      boolean enabled, UUID courseCohortId, Supplier<List<EmbeddingResult>> generator) {
    return enabled ? withCourseScope(courseCohortId, generator) : null;
  }

  /** Ejecuta el cuerpo dentro del alcance RAG del curso.
   * @param <T> tipo del resultado
   * @param courseCohortId curso/cohorte que se atribuye a las llamadas
   * @param body trabajo que invoca al modelo
   * @return lo que devuelve el cuerpo */
  static <T> T withCourseScope(UUID courseCohortId, Supplier<T> body) {
    // Hereda el usuario solo de un alcance RAG de la misma cohorte; el worker
    // de ingesta lo abre sin usuario, así que el uploader no se imputa.
    var current = AiCallScope.current();
    UUID userId = current.domain() == AiCallDomain.RAG
        && Objects.equals(current.courseCohortId(), courseCohortId)
        ? current.userId()
        : null;
    return AiCallScope.with(
        new AiCallAttribution(AiCallDomain.RAG, courseCohortId, userId), body);
  }

  /** Relanza el fallo si es permanente (configuración inválida o vector de otra
   * dimensión): reintentar y reindexar no lo corrige.
   * @param failure fallo capturado al vectorizar un lote */
  static void rethrowIfPermanent(RuntimeException failure) {
    if (!CLASSIFIER.isTransient(failure)) {
      throw failure;
    }
  }
}
