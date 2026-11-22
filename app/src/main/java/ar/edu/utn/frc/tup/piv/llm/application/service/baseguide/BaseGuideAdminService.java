package ar.edu.utn.frc.tup.piv.llm.application.service.baseguide;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.BaseGuidePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.BaseGuidePort.NewVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.baseguide.BaseGuideDiff;
import ar.edu.utn.frc.tup.piv.llm.domain.baseguide.BaseGuideHash;
import ar.edu.utn.frc.tup.piv.llm.domain.baseguide.BaseGuideRules;
import ar.edu.utn.frc.tup.piv.llm.domain.baseguide.BaseGuideSource;
import ar.edu.utn.frc.tup.piv.llm.domain.baseguide.BaseGuideVersion;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Administración de la guía base de una organización: ver la vigente y el
 * historial, comparar versiones, guardar una nueva y volver a una anterior.
 * Una versión nueva hace que las calibraciones que congelaron otra queden
 * marcadas para recalibrar; ninguna evaluación cambia hasta entonces. */
@Service
public class BaseGuideAdminService {
  /** Largo máximo del texto de la guía. */
  public static final int MAX_TEXT = 20_000;
  /** Largo máximo del motivo. */
  public static final int MAX_REASON = 500;

  /** Versiones guardadas. */
  private final BaseGuidePort port;
  /** Guía vigente y versión de plataforma. */
  private final BaseGuideService guides;

  /** @param portParam versiones guardadas
   * @param guidesParam guía vigente y versión de plataforma */
  public BaseGuideAdminService(BaseGuidePort portParam, BaseGuideService guidesParam) {
    this.port = portParam;
    this.guides = guidesParam;
  }

  /** Pedido de una versión nueva.
   * @param text texto completo de la guía
   * @param reason motivo del cambio, obligatorio
   * @param baseVersion versión que el editor tenía cargada
   * @param confirmFloorChange confirmación explícita de que se toca el piso */
  public record SaveCommand(String text, String reason, int baseVersion, boolean confirmFloorChange) { }

  /** Pedido de volver a una versión anterior.
   * @param version versión elegida
   * @param reason motivo, obligatorio
   * @param baseVersion versión que el editor tenía cargada
   * @param confirmFloorChange confirmación explícita de que se toca el piso */
  public record RevertCommand(int version, String reason, int baseVersion, boolean confirmFloorChange) { }

  /** Una fila del historial.
   * @param version la versión
   * @param current si es la vigente */
  public record HistoryEntry(BaseGuideVersion version, boolean current) { }

  /** Diferencias entre dos versiones.
   * @param from versión base
   * @param to versión nueva
   * @param floorChanged si el piso difiere entre ellas
   * @param lines líneas del recorrido */
  public record Diff(int from, int to, boolean floorChanged, List<BaseGuideDiff.Line> lines) { }

  /** @param organizationId organización
   * @return la guía vigente (la de plataforma, número 0, si no guardó ninguna) */
  public BaseGuideVersion current(UUID organizationId) {
    return guides.currentVersion(organizationId);
  }

  /** @param organizationId organización
   * @return el historial, de la más nueva a la más vieja */
  public List<HistoryEntry> history(UUID organizationId) {
    List<BaseGuideVersion> saved = port.history(organizationId);
    if (saved.isEmpty()) {
      return List.of(new HistoryEntry(guides.platformVersion(organizationId), true));
    }
    int latest = saved.get(0).number();
    return saved.stream().map(version -> new HistoryEntry(version, version.number() == latest)).toList();
  }

  /** @param organizationId organización
   * @param number número de versión
   * @return esa versión
   * @throws CodedException 404 si no existe */
  public BaseGuideVersion version(UUID organizationId, int number) {
    return find(organizationId, number);
  }

  /** @param organizationId organización
   * @param from versión base
   * @param to versión nueva
   * @return las diferencias entre ambas
   * @throws CodedException 404 si alguna no existe */
  public Diff diff(UUID organizationId, int from, int to) {
    BaseGuideVersion before = find(organizationId, from);
    BaseGuideVersion after = find(organizationId, to);
    return new Diff(from, to, BaseGuideRules.floorChanged(before.text(), after.text()),
        BaseGuideDiff.between(before.text(), after.text()));
  }

  /**
   * @param organizationId organización
   * @param command texto, motivo y versión leída
   * @param author quien guarda
   * @return la versión nueva, ya vigente
   * @throws CodedException 400 si no vale, 409 si hubo otro cambio o falta
   *     confirmar el piso
   */
  public BaseGuideVersion save(UUID organizationId, SaveCommand command, UUID author) {
    String text = requireText(command.text());
    String reason = requireReason(command.reason());
    BaseGuideVersion current = requireCurrent(organizationId, command.baseVersion());
    if (BaseGuideHash.of(text).equals(current.contentHash())) {
      throw invalid("El texto es igual al de la versión vigente", "text");
    }
    boolean floorChanged = confirmedFloor(current.text(), text, command.confirmFloorChange());
    return append(organizationId, current, new NewVersion(organizationId, BaseGuideSource.ORGANIZATION, text,
        reason, author, null, floorChanged));
  }

  /**
   * Vuelve a una versión anterior, creando una nueva igual a la elegida.
   * @param organizationId organización
   * @param command versión elegida, motivo y versión leída
   * @param author quien vuelve
   * @return la versión nueva, ya vigente
   * @throws CodedException 404, 400 si ya es la vigente, o 409
   */
  public BaseGuideVersion revert(UUID organizationId, RevertCommand command, UUID author) {
    String reason = requireReason(command.reason());
    BaseGuideVersion current = requireCurrent(organizationId, command.baseVersion());
    BaseGuideVersion target = find(organizationId, command.version());
    if (target.contentHash().equals(current.contentHash())) {
      throw invalid("La versión elegida tiene el mismo texto que la vigente", "version");
    }
    boolean floorChanged = confirmedFloor(current.text(), target.text(), command.confirmFloorChange());
    return append(organizationId, current, new NewVersion(organizationId, BaseGuideSource.REVERT, target.text(),
        reason, author, target.number(), floorChanged));
  }

  private BaseGuideVersion append(UUID organizationId, BaseGuideVersion current, NewVersion version) {
    BaseGuideVersion base = current.number() == 0 ? guides.ensureBaseline(organizationId) : current;
    if (current.number() == 0 && base.number() != 1) {
      throw conflict(base.number());
    }
    return port.append(version, base.number()).orElseThrow(() -> conflict(port.latest(organizationId)
        .map(BaseGuideVersion::number).orElse(0)));
  }

  private BaseGuideVersion requireCurrent(UUID organizationId, int baseVersion) {
    BaseGuideVersion current = guides.currentVersion(organizationId);
    if (current.number() != baseVersion) {
      throw conflict(current.number());
    }
    return current;
  }

  private BaseGuideVersion find(UUID organizationId, int number) {
    var saved = port.find(organizationId, number);
    if (saved.isPresent()) {
      return saved.get();
    }
    if (number == 0 && port.latest(organizationId).isEmpty()) {
      return guides.platformVersion(organizationId);
    }
    throw new CodedException(CatalogCodes.LLM_BASE_GUIDE_VERSION_NOT_FOUND,
        "La versión " + number + " de la guía base no existe", Map.of("version", number));
  }

  private static boolean confirmedFloor(String before, String after, boolean confirmed) {
    boolean changed = BaseGuideRules.floorChanged(before, after);
    if (changed && !confirmed) {
      throw new CodedException(CatalogCodes.LLM_BASE_GUIDE_FLOOR_CONFIRMATION_REQUIRED,
          "El cambio modifica las reglas del piso: hace falta confirmarlo con confirm_floor_change",
          Map.of("floor_changed", true));
    }
    return changed;
  }

  private static String requireText(String text) {
    if (text == null || BaseGuideHash.normalize(text).isEmpty()) {
      throw invalid("El texto de la guía es obligatorio", "text");
    }
    if (text.length() > MAX_TEXT) {
      throw invalid("El texto de la guía supera los " + MAX_TEXT + " caracteres", "text");
    }
    return BaseGuideHash.normalize(text);
  }

  private static String requireReason(String reason) {
    if (reason == null || reason.isBlank()) {
      throw invalid("El motivo del cambio es obligatorio", "reason");
    }
    if (reason.strip().length() > MAX_REASON) {
      throw invalid("El motivo supera los " + MAX_REASON + " caracteres", "reason");
    }
    return reason.strip();
  }

  private static CodedException invalid(String detail, String field) {
    return new CodedException(CatalogCodes.LLM_BASE_GUIDE_INVALID, detail, Map.of("field", field));
  }

  private static CodedException conflict(int currentVersion) {
    return new CodedException(CatalogCodes.LLM_BASE_GUIDE_VERSION_CONFLICT,
        "La guía base cambió desde la versión que leíste", Map.of("current_version", currentVersion));
  }
}
