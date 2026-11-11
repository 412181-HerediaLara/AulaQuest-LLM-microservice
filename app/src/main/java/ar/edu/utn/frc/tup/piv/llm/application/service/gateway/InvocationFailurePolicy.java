package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import java.util.Objects;
import java.util.UUID;

/** Política pura del perfil TUTOR (TUTOR y CODE_AGENT); no decide el trato. */
public final class InvocationFailurePolicy {
  /** Decisión para funciones ajenas al perfil TUTOR: detener e ignorar. */
  private final Decision foreign;

  /** Política inmutable sin dependencias de infraestructura. */
  public InvocationFailurePolicy() {
    foreign = stop(Availability.IGNORE);
  }

  /** Acción conceptual; el Gateway no recorre deployments. */
  public enum Action {
    /** Reservada para perfiles futuros; TUTOR nunca la produce. */
    RETRY_SAME,
    /** Considerar el siguiente candidato elegible, sujeto a las restricciones. */
    NEXT_CANDIDATE,
    /** Finalizar sin nuevas llamadas. */
    STOP
  }

  /** Señales propias del Gateway, separadas de las categorías del provider. */
  public enum Signal {
    /** Fallo normalizado de un provider. */
    PROVIDER,
    /** No hubo envío: el almacén de secretos no respondió. */
    SECRET_STORE_UNAVAILABLE,
    /** Se agotó el timeout del intento, no necesariamente el plazo global. */
    ATTEMPT_TIMEOUT,
    /** El breaker no concedió permiso. */
    BREAKER_REJECTED,
    /** Se agotó el presupuesto de la función. */
    BUDGET_EXHAUSTED,
    /** Respuesta rechazada por el schema del Gateway. */
    INVALID_RESPONSE,
    /** Señal preparada para el futuro límite total. */
    DEADLINE_EXHAUSTED,
    /** Se agotaron los intentos compartidos de la operación. */
    ATTEMPT_LIMIT_EXHAUSTED,
    /** Cancelación o interrupción comprobada. */
    CANCELLED,
    /** Función sin configuración utilizable. */
    FUNCTION_UNAVAILABLE,
    /** Nunca cambiar de modelo para evadir un guardarraíl. */
    GUARDRAIL
  }

  /** Restricción que debe comprobar el futuro selector. */
  public enum NextConstraint {
    /** Candidato elegible y con tiempo disponible. */
    ELIGIBLE,
    /** Además, provider y referencia de credencial independientes. */
    INDEPENDENT_ACCESS
  }

  /** Efecto de la señal sobre disponibilidad, independiente de la acción. */
  public enum Availability {
    /** Fallo comprobado de disponibilidad. */
    FAILURE,
    /** El provider respondió, aunque el schema sea inválido. */
    RESPONDED,
    /** Libera el permiso sin contabilizar caída ni éxito del provider.
     * Incluye UNKNOWN y 429; no implementa un limitador de capacidad. */
    IGNORE
  }

  /** Referencias para el futuro selector; nunca material de credenciales.
   * @param providerKey clave del provider instalado
   * @param credentialId referencia de la credencial */
  public record Access(String providerKey, UUID credentialId) { }

  /** Decisión sin causas técnicas ni mensajes libres.
   * @param action acción conceptual
   * @param nextConstraint condición de avance
   * @param availability observación de disponibilidad */
  public record Decision(Action action, NextConstraint nextConstraint, Availability availability) {
    /** Contrato para el futuro recorrido; no habilita failover por sí solo.
     * @param failed acceso que falló
     * @param candidate acceso del próximo candidato ya declarado elegible
     * @param timeAvailable si el plazo de operación permite otro intento
     * @return si puede considerarse ese candidato, sin invocarlo */
    public boolean allowsNext(Access failed, Access candidate, boolean timeAvailable) {
      return action == Action.NEXT_CANDIDATE && timeAvailable
          && (nextConstraint == NextConstraint.ELIGIBLE || independent(failed, candidate));
    }
  }

  /** @param function función de IA; solo el perfil TUTOR adopta esta matriz
   * @param signal señal comprobada del Gateway o provider
   * @param failure metadata normalizada, UNKNOWN para señales del Gateway
   * @return decisión segura; no modifica perfiles legacy */
  public Decision decide(ModelFunction function, Signal signal, ProviderFailure failure) {
    Objects.requireNonNull(signal, "signal");
    Objects.requireNonNull(failure, "failure");
    if (function == null || !function.tutorProfile()) {
      return foreign;
    }
    return switch (signal) {
      case PROVIDER -> provider(failure);
      case ATTEMPT_TIMEOUT -> next(Availability.FAILURE);
      case BREAKER_REJECTED, SECRET_STORE_UNAVAILABLE -> next(Availability.IGNORE);
      case INVALID_RESPONSE -> stop(Availability.RESPONDED);
      default -> stop(Availability.IGNORE);
    };
  }

  private Decision provider(ProviderFailure failure) {
    return switch (failure.category()) {
      // REQUEST_TOO_LARGE: only a configured backup with a larger limit can
      // serve the same bytes; the switch is audited like any other.
      case INVALID_CONFIGURATION, RESOURCE_NOT_FOUND, CAPACITY_LIMITED, REQUEST_TOO_LARGE ->
          next(Availability.IGNORE);
      case ACCESS_DENIED -> new Decision(Action.NEXT_CANDIDATE, NextConstraint.INDEPENDENT_ACCESS, Availability.IGNORE);
      case TIMEOUT, TRANSPORT_FAILURE, PROVIDER_FAILURE -> next(Availability.FAILURE);
      default -> stop(Availability.IGNORE);
    };
  }

  private static Decision stop(Availability availability) {
    return new Decision(Action.STOP, NextConstraint.ELIGIBLE, availability);
  }

  private static Decision next(Availability availability) {
    return new Decision(Action.NEXT_CANDIDATE, NextConstraint.ELIGIBLE, availability);
  }

  private static boolean independent(Access failed, Access candidate) {
    return failed != null && candidate != null
        && failed.providerKey() != null && !failed.providerKey().isBlank()
        && candidate.providerKey() != null && !candidate.providerKey().isBlank()
        && !failed.providerKey().equalsIgnoreCase(candidate.providerKey())
        && failed.credentialId() != null && candidate.credentialId() != null
        && !failed.credentialId().equals(candidate.credentialId());
  }
}
