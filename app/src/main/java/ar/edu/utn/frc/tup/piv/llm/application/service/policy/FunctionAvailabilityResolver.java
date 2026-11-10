package ar.edu.utn.frc.tup.piv.llm.application.service.policy;

import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.ModelCandidate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.RuntimeChain;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import java.time.Instant;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

/** Única puerta para saber si una función de IA está disponible.
 * Replica lo que decidía cada llamador: key personal del curso, modelo de
 * la organización y los {@code enabled} de la función, del override del
 * curso y de la cadena del tutor. Sin políticas todavía: el modo es siempre
 * ORGANIZATION y no hay cambios pendientes. Solo acá se lee {@code enabled}. */
public final class FunctionAvailabilityResolver {
  /** Sin key personal: decide solo la configuración de la organización. */
  public static final FunctionAvailabilityResolver ORGANIZATION_ONLY =
      new FunctionAvailabilityResolver(null);

  /** Activaciones de la key personal, o {@code null}. */
  private final PersonalKeyRouting personalKeys;

  /** @return un resolver sin key personal: decide solo la organización */
  public static FunctionAvailabilityResolver none() {
    return ORGANIZATION_ONLY;
  }

  /** @param chain cadena del tutor y su {@code enabled}
   * @return la consulta del tutor, con la key personal del curso */
  public static Query tutorQuery(Supplier<RuntimeChain> chain) {
    return chainQuery(ModelFunction.TUTOR, PersonalKeyUse.TUTOR, chain);
  }

  /** @param function función de IA
   * @return si hay una key personal usable para el tutor o el clasificador
   *     (no sustituye la revalidación del despacho); otras funciones, no */
  public boolean hasPersonal(ModelFunction function) {
    return switch (function) {
      case TUTOR -> personal(query(function, PersonalKeyUse.TUTOR,
          Optional::empty)).isPresent();
      case MODERATOR -> personal(query(function, PersonalKeyUse.MODERATOR,
          Optional::empty)).isPresent();
      default -> false;
    };
  }

  /** @param personalKeysParam activaciones de la key personal, o null */
  public FunctionAvailabilityResolver(PersonalKeyRouting personalKeysParam) {
    this.personalKeys = personalKeysParam;
  }

  /** @param function función de IA
   * @param use uso de key personal, o null si va con la de la organización
   * @param config modelo asignado y su {@code enabled} (el del curso si lo
   *     personalizó); se lee solo cuando hace falta
   * @return la consulta sobre la configuración plana de la función */
  public static Query query(ModelFunction function, PersonalKeyUse use,
      Supplier<Optional<FunctionModelConfiguration>> config) {
    return new Query(function, use, config, null);
  }

  /** @param function función de IA
   * @param use uso de key personal, o null
   * @param chain cadena de candidatos y su {@code enabled}
   * @return la consulta sobre una cadena, cuyo {@code enabled} corta antes
   *     que la key personal */
  public static Query chainQuery(ModelFunction function, PersonalKeyUse use,
      Supplier<RuntimeChain> chain) {
    return new Query(function, use, null, chain);
  }

  /** Decide con el orden de hoy: la key personal va antes que
   * {@code enabled}, salvo en la cadena del tutor, que corta primero.
   * @param query función y fuentes de configuración
   * @return disponibilidad; con key personal no consulta la organización */
  public Decision decide(Query query) {
    if (query.chain() != null) {
      var organization = organization(query);
      if (organization.unavailable()) {
        return organization;
      }
      return personal(query).map(organization::withPersonal)
          .orElse(organization);
    }
    return personal(query).map(Decision::personalFirst)
        .orElseGet(() -> organization(query));
  }

  /** @param query función y uso de la llamada
   * @return la key personal usable ahora (suspendidas, de otra organización
   *     o con el alumno en su tope no cuentan), o vacío */
  public Optional<ModelCandidate> personal(Query query) {
    if (personalKeys == null || query.use() == null) {
      return Optional.empty();
    }
    var scope = AiCallScope.current();
    return switch (query.use()) {
      case GENERATOR -> personalKeys.generator(scope);
      case TUTOR -> personalKeys.tutor(scope);
      default -> personalKeys.resolve(query.use(), scope);
    };
  }

  /** @param query función y fuente de configuración
   * @return si la organización sirve la función; no, si no tiene modelo o si
   *     está apagada (función, override del curso o cadena) */
  public Decision organization(Query query) {
    if (query.chain() != null) {
      var chain = query.chain().get();
      return chain.enabled() ? Decision.organization(null, chain)
          : Decision.unavailable(Reason.FUNCTION_OFF);
    }
    return query.config().get()
        .map(config -> config.enabled() ? Decision.organization(config, null)
            : Decision.unavailable(Reason.FUNCTION_OFF))
        .orElseGet(() -> Decision.unavailable(Reason.NOT_ASSIGNED));
  }

  /** Estado de la función para la llamada. */
  public enum Status {
    /** Sirve. */
    AVAILABLE,
    /** Sirve con menos (RAG léxico); hoy no se produce. */
    DEGRADED,
    /** No sirve. */
    UNAVAILABLE
  }

  /** Quién sirve. */
  public enum Source {
    /** La key personal del docente. */
    PERSONAL,
    /** La key y el modelo de la organización. */
    ORGANIZATION,
    /** Nadie. */
    NONE
  }

  /** Por qué no está disponible. */
  public enum Reason {
    /** La función no tiene modelo asignado. */
    NOT_ASSIGNED,
    /** La función está apagada (función, override o cadena). */
    FUNCTION_OFF
  }

  /** Modo efectivo; hoy no hay políticas, así que es ORGANIZATION. */
  public enum Mode {
    /** Sirve la key de la organización; la del docente tiene prioridad. */
    ORGANIZATION
  }

  /** Cambio de modo programado; hoy no existe ninguno.
   * @param mode modo al que pasa
   * @param effectiveAt desde cuándo */
  public record PendingChange(Mode mode, Instant effectiveAt) { }

  /** @param function función consultada
   * @param use uso de key personal, o null
   * @param config configuración plana, o null si se consulta una cadena
   * @param chain cadena de candidatos, o null si se consulta la plana */
  public record Query(ModelFunction function, PersonalKeyUse use,
      Supplier<Optional<FunctionModelConfiguration>> config,
      Supplier<RuntimeChain> chain) { }

  /** Resultado de la consulta.
   * @param status disponibilidad
   * @param primary quién sirve primero
   * @param secondary quién respalda si falla el primero
   * @param reason motivo si no está disponible, o null
   * @param outcome modo, cambio pendiente y lo elegido */
  public record Decision(Status status, Source primary, Source secondary,
      Reason reason, Outcome outcome) {
    private static Decision organization(FunctionModelConfiguration config,
        RuntimeChain chain) {
      return new Decision(Status.AVAILABLE, Source.ORGANIZATION, Source.NONE,
          null, Outcome.of(new Chosen(Optional.empty(),
              Optional.ofNullable(config), Optional.ofNullable(chain))));
    }

    private static Decision unavailable(Reason reason) {
      return new Decision(Status.UNAVAILABLE, Source.NONE, Source.NONE,
          reason, Outcome.of(Chosen.NOTHING));
    }

    private static Decision personalFirst(ModelCandidate candidate) {
      return new Decision(Status.AVAILABLE, Source.PERSONAL,
          Source.ORGANIZATION, null, Outcome.of(new Chosen(
              Optional.of(candidate), Optional.empty(), Optional.empty())));
    }

    private Decision withPersonal(ModelCandidate candidate) {
      var chosen = outcome.chosen();
      return new Decision(status, Source.PERSONAL, Source.ORGANIZATION, null,
          Outcome.of(new Chosen(Optional.of(candidate), chosen.config(),
              chosen.chain())));
    }

    /** @return si la función no puede servirse */
    public boolean unavailable() {
      return status == Status.UNAVAILABLE;
    }

    /** @param <X> excepción que se lanza
     * @param notAssigned mensaje si no hay modelo asignado
     * @param off mensaje si la función está apagada
     * @param failure arma la excepción con el mensaje
     * @return el modelo asignado de la organización
     * @throws X si la organización no puede servir la función */
    public <X extends RuntimeException> FunctionModelConfiguration configOrThrow(
        String notAssigned, String off, Function<String, X> failure) {
      if (unavailable()) {
        throw failure.apply(reason == Reason.NOT_ASSIGNED ? notAssigned : off);
      }
      return outcome.chosen().config().orElseThrow();
    }

    /** @param <X> excepción que se lanza
     * @param message mensaje si la función no está disponible
     * @param failure arma la excepción con el mensaje
     * @return esta misma decisión
     * @throws X si la función no está disponible */
    public <X extends RuntimeException> Decision orThrow(String message,
        Function<String, X> failure) {
      if (unavailable()) {
        throw failure.apply(message);
      }
      return this;
    }

    /** @return la key personal elegida, o null si no hay */
    public ModelCandidate personalOrNull() {
      return outcome.chosen().personal().orElse(null);
    }

    /** @return modo efectivo */
    public Mode effectiveMode() {
      return outcome.effectiveMode();
    }

    /** @return cambio de modo programado, si hay */
    public Optional<PendingChange> pending() {
      return outcome.pending();
    }

    /** @return desde cuándo reintentar, o null */
    public Instant retryAfter() {
      return outcome.retryAfter();
    }

    /** @return key personal elegida, si hay */
    public Optional<ModelCandidate> personal() {
      return outcome.chosen().personal();
    }

    /** @return modelo asignado de la organización, si se consultó */
    public Optional<FunctionModelConfiguration> organizationConfig() {
      return outcome.chosen().config();
    }
  }

  /** Detalle de una decisión.
   * @param effectiveMode modo efectivo
   * @param pending cambio de modo programado
   * @param retryAfter desde cuándo reintentar, o null
   * @param chosen key o modelo elegido */
  public record Outcome(Mode effectiveMode, Optional<PendingChange> pending,
      Instant retryAfter, Chosen chosen) {
    private static Outcome of(Chosen chosen) {
      return new Outcome(Mode.ORGANIZATION, Optional.empty(), null, chosen);
    }
  }

  /** Lo que se eligió.
   * @param personal key personal
   * @param config modelo asignado de la organización
   * @param chain cadena de la organización */
  public record Chosen(Optional<ModelCandidate> personal,
      Optional<FunctionModelConfiguration> config,
      Optional<RuntimeChain> chain) {
    /** Nada elegido. */
    private static final Chosen NOTHING =
        new Chosen(Optional.empty(), Optional.empty(), Optional.empty());
  }
}
