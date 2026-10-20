package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/** Estado de una versión de material del RAG (LLM-EP09-H06, #3981).
 * Solo se activa una versión {@link #READY}; {@link #FAILED} vuelve a
 * {@link #QUEUED}, una activa reemplazada vuelve a {@link #READY} (#3986) y
 * {@link #RETIRED} es final. Fuera de la tabla se lanza
 * {@link InvalidMaterialVersionTransitionException}; quien persiste el estado
 * la consulta antes de escribir. */
public enum MaterialVersionState {
  /** Encolada, a la espera de que la ingesta la tome. */
  QUEUED,
  /** La ingesta la está procesando. */
  RUNNING,
  /** La ingesta falló; puede volver a encolarse. */
  FAILED,
  /** Indexada y lista, todavía sin participar en búsquedas. */
  READY,
  /** La versión que usan las búsquedas. */
  ACTIVE,
  /** Fuera de uso para siempre; se conserva para auditoría. */
  RETIRED;

  /** Tabla de transiciones autorizadas, exhaustiva sobre el origen.
   * @return estados a los que se puede pasar desde este (inmodificable) */
  public Set<MaterialVersionState> allowedTargets() {
    return Collections.unmodifiableSet(
        switch (this) {
          case QUEUED -> EnumSet.of(RUNNING, RETIRED);
          case RUNNING -> EnumSet.of(READY, FAILED);
          case FAILED -> EnumSet.of(QUEUED, RETIRED);
          case READY -> EnumSet.of(ACTIVE, RETIRED);
          // Reemplazada por una versión más nueva: queda lista para un rollback.
          case ACTIVE -> EnumSet.of(READY, RETIRED);
          case RETIRED -> EnumSet.noneOf(MaterialVersionState.class);
        });
  }

  /** @param target estado destino
   * @return {@code true} si la transición está autorizada */
  public boolean canTransitionTo(MaterialVersionState target) {
    return target != null && allowedTargets().contains(target);
  }

  /** Valida la transición y devuelve el nuevo estado.
   * @param target estado destino
   * @return {@code target}, si la transición está autorizada
   * @throws InvalidMaterialVersionTransitionException si no lo está */
  public MaterialVersionState transitionTo(MaterialVersionState target) {
    if (!canTransitionTo(target)) {
      throw new InvalidMaterialVersionTransitionException(this, target);
    }
    return target;
  }

  /** @return {@code true} si no admite ninguna transición ({@link #RETIRED}) */
  public boolean isTerminal() {
    return allowedTargets().isEmpty();
  }

  /** @return {@code true} si la versión participa en búsquedas */
  public boolean isSearchable() {
    return this == ACTIVE;
  }

  /** Estado de una versión ya indexada, a partir de su fila en
   * {@code rag_documents} (#3980).
   * @param active si la versión es la activa del material
   * @param retired si la versión fue retirada explícitamente
   * @return {@link #RETIRED}, {@link #ACTIVE} o {@link #READY} */
  public static MaterialVersionState ofIndexed(boolean active, boolean retired) {
    if (retired) {
      return RETIRED;
    }
    return active ? ACTIVE : READY;
  }

  /** Estado de una versión que todavía no tiene documento, a partir de su
   * trabajo de ingesta (#3980). Un trabajo en la DLQ es una versión fallida.
   * Los diferidos ({@link RagJobState#DEFERRED_NO_AI}) vuelven a
   * {@link #QUEUED}: cuando la cohorte tenga IA el worker los reanuda.
   * @param jobState estado del trabajo de ingesta
   * @return {@link #QUEUED}, {@link #RUNNING} o {@link #FAILED}
   * @throws IllegalArgumentException si el trabajo terminó bien: entonces la
   *     versión tiene documento y su estado sale de {@link #ofIndexed} */
  public static MaterialVersionState ofPendingJob(RagJobState jobState) {
    if (jobState == null) {
      throw new IllegalArgumentException("El estado del trabajo de ingesta es obligatorio");
    }
    return switch (jobState) {
      case QUEUED -> QUEUED;
      case RUNNING -> RUNNING;
      case FAILED, DEAD_LETTER -> FAILED;
      case DEFERRED_NO_AI -> QUEUED;
      case SUCCEEDED ->
          throw new IllegalArgumentException(
              "Un trabajo terminado tiene documento: su estado sale de la versión indexada");
    };
  }
}
