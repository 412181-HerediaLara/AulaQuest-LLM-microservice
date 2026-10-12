package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/** Política de severidad que se puede cambiar sin reiniciar (EP-08, MOD-H10a).
 * Es el clasificador que ven el router, el calibrador y la configuración: cada
 * consulta va a la política vigente, así que reemplazarla alcanza a todos a la
 * vez. Arranca con la política del application.yml. Dominio puro. */
public final class ReloadableSeverityClassifier extends SeverityClassifier {

  /** Política vigente. */
  private final AtomicReference<SeverityClassifier> current;

  /** @param initial política inicial (la del application.yml)
   * @throws IllegalArgumentException si initial es null o ya es recargable */
  public ReloadableSeverityClassifier(SeverityClassifier initial) {
    super(Map.of());
    this.current = new AtomicReference<>(checked(initial));
  }

  /** Desde la próxima consulta rige la nueva política.
   * @param next política nueva
   * @throws IllegalArgumentException si next es null o ya es recargable */
  public void replace(SeverityClassifier next) {
    current.set(checked(next));
  }

  /** @param result respuesta ya clasificada por el proveedor
   * @return su veredicto, con la severidad de la política vigente */
  @Override
  public ProviderVerdict assess(ClassificationResult result) {
    return current.get().assess(result);
  }

  /** @param result resultado ya clasificado, o null
   * @return su severidad según la política vigente */
  @Override
  ModerationSeverity severity(ClassificationResult result) {
    return current.get().severity(result);
  }

  /** @param provider id del proveedor
   * @return sus umbrales vigentes */
  @Override
  public SeverityThresholds thresholdsFor(String provider) {
    return current.get().thresholdsFor(provider);
  }

  /** @param provider id del proveedor
   * @return su mapa de categorías vigente, o vacío si usa umbrales */
  @Override
  public Optional<Map<String, ModerationSeverity>> categoriesFor(String provider) {
    return current.get().categoriesFor(provider);
  }

  /** @param policy política a guardar
   * @return la misma política
   * @throws IllegalArgumentException si es null o es otra recargable */
  private static SeverityClassifier checked(SeverityClassifier policy) {
    if (policy == null || policy instanceof ReloadableSeverityClassifier) {
      throw new IllegalArgumentException("La política debe ser una SeverityClassifier concreta");
    }
    return policy;
  }
}
