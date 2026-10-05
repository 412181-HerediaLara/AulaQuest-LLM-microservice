package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/** Estado de una versión de material del RAG (LLM-EP09-H06, #3981).
 * Solo se activa una versión {@link #READY}; {@link #FAILED} puede volver a
 * {@link #QUEUED} (reintento) y {@link #RETIRED} es final. Una transición
 * fuera de la tabla lanza {@link InvalidMaterialVersionTransitionException}.
 * Regla pura: quien persiste el estado (activación atómica, #4604) la
 * consulta antes de escribir. */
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
          case ACTIVE -> EnumSet.of(RETIRED);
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
}
