package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/** Convierte un resultado de clasificación en severidad (EP-08, H03-02/H03-03).
 * Umbrales por proveedor (H-6); sin marcar es BAJA. El safeguard usa su mapa
 * de categorías; una fuera del mapa es MEDIA. Marcado con score bajo nuestra
 * media es BAJA a propósito hasta calibrar (MOD-H05); la decisión la
 * publica como ALLOW: ver {@link ModerationDecision#verdict}. Dominio puro. */
public class SeverityClassifier {

  /** Clave de los umbrales para un proveedor sin entrada propia. */
  public static final String DEFAULT_PROVIDER_KEY = "default";
  /** Umbral MEDIA de respaldo si no hay ni proveedor ni default. */
  private static final double FALLBACK_MEDIA = 0.5;
  /** Umbral ALTA de respaldo si no hay ni proveedor ni default. */
  private static final double FALLBACK_ALTA = 0.85;

  /** Umbrales de severidad por id de proveedor. */
  private final Map<String, SeverityThresholds> thresholdsByProvider;
  /** Severidad por categoría (en mayúsculas), por id de proveedor. */
  private final Map<String, Map<String, ModerationSeverity>> severityByCategory;

  /** @param thresholdsParam umbrales por id de proveedor */
  public SeverityClassifier(Map<String, SeverityThresholds> thresholdsParam) {
    this(thresholdsParam, Map.of());
  }

  /** @param thresholdsParam umbrales por id de proveedor
   * @param byCategoryParam severidad por categoría, por id de proveedor */
  public SeverityClassifier(
      Map<String, SeverityThresholds> thresholdsParam,
      Map<String, Map<String, ModerationSeverity>> byCategoryParam) {
    this.thresholdsByProvider = Map.copyOf(thresholdsParam != null ? thresholdsParam : Map.of());
    this.severityByCategory =
        byCategoryParam == null
            ? Map.of()
            : byCategoryParam.entrySet().stream()
                .collect(
                    Collectors.toUnmodifiableMap(
                        Map.Entry::getKey,
                        e ->
                            e.getValue().entrySet().stream()
                                .collect(
                                    Collectors.toUnmodifiableMap(
                                        c -> c.getKey().toUpperCase(Locale.ROOT),
                                        Map.Entry::getValue))));
  }

  /** Único punto donde la respuesta de un proveedor pasa a veredicto: la usan
   * el router (producción) y quien reproduce respuestas grabadas (calibrador,
   * reporte del corpus). No pensado para extensión.
   * @param result respuesta ya clasificada por el proveedor
   * @return su veredicto, con la severidad de la política vigente
   * @throws IllegalArgumentException si result es null */
  public ProviderVerdict assess(ClassificationResult result) {
    if (result == null) {
      throw new IllegalArgumentException("result no puede ser null");
    }
    return new ProviderVerdict(
        severity(result), result.category(), result.score(), result.provider());
  }

  /** Severidad de un resultado. Solo {@link #assess} la usa: fuera de este
   * paquete se pide el veredicto. A diferencia de assess, acepta null.
   * @param result resultado ya clasificado (score 0..1), o null
   * @return BAJA, MEDIA o ALTA; BAJA si result es null o no está marcado */
  ModerationSeverity severity(ClassificationResult result) {
    if (result == null || !result.flagged()) {
      return ModerationSeverity.BAJA;
    }
    Map<String, ModerationSeverity> byCategory = severityByCategory.get(result.provider());
    if (byCategory != null) {
      return byCategory.getOrDefault(
          result.category().toUpperCase(Locale.ROOT), ModerationSeverity.MEDIA);
    }
    SeverityThresholds thresholds = resolve(result.provider());
    double score = result.score();
    if (score >= thresholds.alta()) {
      return ModerationSeverity.ALTA;
    }
    if (score >= thresholds.media()) {
      return ModerationSeverity.MEDIA;
    }
    return ModerationSeverity.BAJA;
  }

  /** Umbrales vigentes de un proveedor (los usa el calibrador para comparar).
   * No pensado para extensión.
   * @param provider id del proveedor
   * @return sus umbrales, los default o los de respaldo */
  public SeverityThresholds thresholdsFor(String provider) {
    return resolve(provider);
  }

  /** Mapa de categorías de un proveedor que decide por categoría (safeguard).
   * No pensado para extensión.
   * @param provider id del proveedor
   * @return el mapa (inmodificable), o vacío si el proveedor usa umbrales */
  public Optional<Map<String, ModerationSeverity>> categoriesFor(String provider) {
    return Optional.ofNullable(severityByCategory.get(provider));
  }

  /** @param provider id del proveedor
   * @return sus umbrales, los default o los de respaldo */
  private SeverityThresholds resolve(String provider) {
    SeverityThresholds own = thresholdsByProvider.get(provider);
    if (own != null) {
      return own;
    }
    return thresholdsByProvider.getOrDefault(
        DEFAULT_PROVIDER_KEY, new SeverityThresholds(FALLBACK_MEDIA, FALLBACK_ALTA));
  }
}
