package ar.edu.utn.frc.tup.piv.llm.application.service.baseguide;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.BaseGuidePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.BaseGuidePort.NewVersion;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PlatformBaseGuidePort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.baseguide.BaseGuideContext;
import ar.edu.utn.frc.tup.piv.llm.domain.baseguide.BaseGuideHash;
import ar.edu.utn.frc.tup.piv.llm.domain.baseguide.BaseGuideSource;
import ar.edu.utn.frc.tup.piv.llm.domain.baseguide.BaseGuideVersion;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Qué guía base ven los evaluadores. Regla única: la guía vigente de la
 * organización va siempre; una calibración la congela al empezar y el evaluador
 * usa la versión con la que se certificó, aunque la organización publique otra. */
@Service
public class BaseGuideService {
  /**
   * Motivo de la copia de la versión de plataforma que se materializa al usarla
   * por primera vez.
   */
  public static final String BASELINE_REASON = "Versión de plataforma";

  /** Versiones por organización y calibraciones que las congelaron. */
  private final BaseGuidePort port;
  /** Semilla de plataforma. */
  private final PlatformBaseGuidePort platform;

  /** @param portParam versiones guardadas y congeladas
   * @param platformParam versión de plataforma */
  public BaseGuideService(BaseGuidePort portParam, PlatformBaseGuidePort platformParam) {
    this.port = portParam;
    this.platform = platformParam;
  }

  /**
   * @param organizationId organización a la que se le muestra
   * @return la versión de plataforma tal como la ve quien todavía no tiene
   *     copia propia (número 0)
   */
  public BaseGuideVersion platformVersion(UUID organizationId) {
    String text = BaseGuideHash.normalize(platform.text());
    return new BaseGuideVersion(null, organizationId, 0, BaseGuideSource.PLATFORM, text, BaseGuideHash.of(text),
        BASELINE_REASON, null, null, false, null);
  }

  /** @param organizationId organización
   * @return su guía vigente; la de plataforma (número 0) si no guardó ninguna */
  public BaseGuideVersion currentVersion(UUID organizationId) {
    return port.latest(organizationId).orElseGet(() -> platformVersion(organizationId));
  }

  /** Guarda la copia de plataforma como versión 1 si la organización no tiene
   * ninguna: una versión congelada tiene que poder recuperarse aunque la
   * plataforma cambie su texto después.
   * @param organizationId organización
   * @return la vigente, que existe en la base */
  public BaseGuideVersion ensureBaseline(UUID organizationId) {
    Optional<BaseGuideVersion> existing = port.latest(organizationId);
    if (existing.isPresent()) {
      return existing.get();
    }
    var copy = new NewVersion(organizationId, BaseGuideSource.PLATFORM,
        BaseGuideHash.normalize(platform.text()), BASELINE_REASON, null, null, false);
    return port.append(copy, 0).or(() -> port.latest(organizationId)).orElseThrow();
  }

  /** Congela la guía vigente de la organización con la calibración que empieza.
   * @param organizationId organización de la calibración
   * @param runId calibración que se certifica */
  public void freezeForRun(UUID organizationId, UUID runId) {
    port.freeze(runId, ensureBaseline(organizationId));
  }

  /**
   * Guía de una calibración que corre: la que congeló al empezar; una anterior
   * a esta función no congeló ninguna y usa la de plataforma, que no depende de
   * nadie.
   * @param runId calibración
   * @return la guía de la corrida
   */
  public BaseGuideContext forRun(UUID runId) {
    return runId == null ? currentContext() : port.frozenFor(runId).map(BaseGuideVersion::context)
        .orElseGet(() -> platformVersion(null).context());
  }

  /**
   * Guía con la que se evalúa un intento: la de la calibración que gobierna, y
   * sin calibración (o con una anterior a esta función) la vigente de la
   * organización.
   * @param governingRunId calibración que rige, o nulo
   * @return la guía a aplicar
   */
  public BaseGuideContext forEvaluation(UUID governingRunId) {
    return governingRunId == null ? currentContext()
        : port.frozenFor(governingRunId).map(BaseGuideVersion::context).orElseGet(this::currentContext);
  }

  /**
   * @return la guía vigente de la organización de la operación en curso; la de
   *     plataforma si no hay organización
   */
  public BaseGuideContext currentContext() {
    return OrganizationScopeContext.current().map(this::currentVersion).orElseGet(() -> platformVersion(null))
        .context();
  }

  /** @param runId calibración que gobierna
   * @return la versión con la que se certificó, si la congeló */
  public Optional<BaseGuideVersion> frozenFor(UUID runId) {
    return port.frozenFor(runId);
  }

  /**
   * @param runId calibración que rige al curso
   * @param courseId curso de la calibración
   * @return si esa calibración rige hoy al curso y la organización publicó otra
   *     guía que la que congeló
   */
  public boolean isGoverningOutdated(UUID runId, UUID courseId) {
    return port.governs(courseId, runId) && isOutdated(runId);
  }

  /**
   * @param runId calibración
   * @return si la organización publicó una guía con otro texto que la que esa
   *     calibración congeló
   */
  public boolean isOutdated(UUID runId) {
    return port.frozenFor(runId)
        .map(frozen -> !port.latest(frozen.organizationId()).map(BaseGuideVersion::contentHash)
            .orElse(frozen.contentHash()).equals(frozen.contentHash()))
        .orElse(false);
  }
}
