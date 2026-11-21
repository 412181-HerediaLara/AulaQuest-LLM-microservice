package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.functiongate.FunctionModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentKeySettingsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentKeySettingsPort.Settings;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Interruptor de las keys de alumnos de la organización. Sin fila está
 * apagado; con el Agente de código en {@code OFF}, la primera lectura lo apaga
 * de verdad y queda bloqueado hasta que el agente vuelva. */
@Service
public class StudentKeySettingsService {
  /** Motivo del apagado automático por el Agente de código en {@code OFF}. */
  public static final String CODE_AGENT_OFF = "CODE_AGENT_OFF";
  /** Código del error cuando el interruptor está bloqueado. */
  public static final String LOCKED_CODE = "STUDENT_KEYS_LOCKED_BY_CODE_AGENT";
  /** Detalle del error de bloqueo. */
  private static final String LOCKED_DETAIL =
      "Prendé el Agente de código de la organización para usar keys de alumnos.";
  /** Estado HTTP del bloqueo. */
  private static final int HTTP_CONFLICT = 409;

  /** Filas del interruptor. */
  private final StudentKeySettingsPort settings;
  /** Modo vigente de cada función. */
  private final FunctionModePort modes;
  /** Reloj del servicio. */
  private final Clock clock;

  /** @param settingsParam filas del interruptor
   * @param modesParam modo vigente de cada función
   * @param clockParam reloj */
  public StudentKeySettingsService(StudentKeySettingsPort settingsParam, FunctionModePort modesParam,
      Clock clockParam) {
    this.settings = settingsParam;
    this.modes = modesParam;
    this.clock = clockParam;
  }

  /** @param organization organización
   * @return el estado guardado, aplicando antes el apagado por el Agente de código */
  public State current(UUID organization) {
    boolean locked = locked(organization);
    Optional<Settings> row = settings.find(organization);
    if (locked && row.filter(Settings::enabled).isPresent()) {
      Instant now = clock.instant();
      settings.save(new Settings(organization, false, CODE_AGENT_OFF, null, now));
      return new State(false, true, CODE_AGENT_OFF, CODE_AGENT_OFF, null, now);
    }
    String lockedReason = locked ? CODE_AGENT_OFF : null;
    return row.map(found -> new State(found.enabled(), locked, lockedReason, found.disabledReason(),
            found.updatedBy(), found.updatedAt()))
        .orElseGet(() -> new State(false, locked, lockedReason, null, null, null));
  }

  /** @param organization organización
   * @return si los alumnos de la organización pueden usar sus keys */
  public boolean studentKeysOn(UUID organization) {
    return current(organization).enabled();
  }

  /** @param organization organización
   * @param enabled estado pedido
   * @param actor ADMIN que lo cambia
   * @return el estado guardado
   * @throws CodedException 409 si está bloqueado y se intenta prender */
  public State switchTo(UUID organization, boolean enabled, UUID actor) {
    State current = current(organization);
    if (enabled && current.locked()) {
      throw CodedException.withStatus(HTTP_CONFLICT, LOCKED_CODE, LOCKED_DETAIL);
    }
    if (!enabled && current.locked()) {
      return current;
    }
    Instant now = clock.instant();
    settings.save(new Settings(organization, enabled, null, actor, now));
    return new State(enabled, current.locked(), current.lockedReason(), null, actor, now);
  }

  /** @param organization organización
   * @throws CodedException 409 si el Agente de código está en {@code OFF} */
  public void requireUnlocked(UUID organization) {
    if (current(organization).locked()) {
      throw CodedException.withStatus(HTTP_CONFLICT, LOCKED_CODE, LOCKED_DETAIL);
    }
  }

  /** @param organization organización
   * @param provider identificador público del proveedor
   * @return si el proveedor se ofrece a los alumnos; sin fila, sí */
  public boolean providerOn(UUID organization, String provider) {
    return settings.providers(organization).getOrDefault(provider, true);
  }

  /** @param organization organización
   * @param provider identificador público del proveedor
   * @param enabled si queda habilitado
   * @param actor ADMIN que lo cambia
   * @throws CodedException 409 si el Agente de código está en {@code OFF} */
  public void setProvider(UUID organization, String provider, boolean enabled, UUID actor) {
    requireUnlocked(organization);
    settings.saveProvider(organization, provider, enabled, actor, clock.instant());
  }

  /** @param organization organización
   * @return si los profesores pueden agregar proveedores y modelos; sin fila, no */
  public boolean teachersCanAdd(UUID organization) {
    return settings.teachersCanAdd(organization);
  }

  /** @param organization organización
   * @param allowed si los profesores pueden agregar
   * @param actor ADMIN que lo cambia
   * @throws CodedException 409 si el Agente de código está en {@code OFF} */
  public void setTeachersCanAdd(UUID organization, boolean allowed, UUID actor) {
    requireUnlocked(organization);
    settings.saveTeachersCanAdd(organization, allowed, actor, clock.instant());
  }

  private boolean locked(UUID organization) {
    FunctionMode mode = modes.find(organization, ModelFunction.CODE_AGENT)
        .map(FunctionModePort.Entry::mode).orElse(FunctionMode.ORGANIZATION);
    return mode == FunctionMode.OFF;
  }

  // - enabled: si los alumnos usan sus keys
  // - locked: si el Agente de código en OFF bloquea el interruptor
  // - lockedReason: CODE_AGENT_OFF si está bloqueado, si no null
  // - disabledReason: CODE_AGENT_OFF si lo apagó el sistema, si no null
  // - updatedBy / updatedAt: de la fila, o null sin fila
  public record State(boolean enabled, boolean locked, String lockedReason, String disabledReason, UUID updatedBy,
      Instant updatedAt) { }
}
