package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/** Política de severidad que se puede cambiar sin reiniciar (EP-08, MOD-H10a).
 * Es el clasificador que ven el router, el calibrador y la configuración: cada
 * consulta va a la política vigente de la organización de la llamada, y si esa
 * organización no activó ninguna, a la del application.yml. Reemplazar la de una
 * organización no toca a las demás. Dominio puro. */
public final class ReloadableSeverityClassifier extends SeverityClassifier {

  /** Política del application.yml: rige donde la organización no activó otra. */
  private final AtomicReference<SeverityClassifier> fallback;
  /** Política activa de cada organización. */
  private final Map<UUID, SeverityClassifier> byOrganization = new ConcurrentHashMap<>();
  /** Organización de la llamada en curso. */
  private final Supplier<Optional<UUID>> organization;

  /** @param initial política inicial (la del application.yml)
   * @throws IllegalArgumentException si initial es null o ya es recargable */
  public ReloadableSeverityClassifier(SeverityClassifier initial) {
    this(initial, Optional::empty);
  }

  /** @param initial política inicial (la del application.yml)
   * @param organizationParam quién dice de qué organización es la llamada en curso
   * @throws IllegalArgumentException si initial es null o ya es recargable */
  public ReloadableSeverityClassifier(SeverityClassifier initial, Supplier<Optional<UUID>> organizationParam) {
    super(Map.of());
    this.fallback = new AtomicReference<>(checked(initial));
    this.organization = organizationParam;
  }

  /** Desde la próxima consulta rige la nueva política donde no hay una propia.
   * @param next política nueva
   * @throws IllegalArgumentException si next es null o ya es recargable */
  public void replace(SeverityClassifier next) {
    fallback.set(checked(next));
  }

  /** Desde la próxima consulta rige la nueva política para esa organización.
   * @param organizationId organización que la activó
   * @param next política nueva
   * @throws IllegalArgumentException si next es null o ya es recargable */
  public void replace(UUID organizationId, SeverityClassifier next) {
    byOrganization.put(organizationId, checked(next));
  }

  /** Desde la próxima consulta esa organización vuelve a la del application.yml.
   * @param organizationId organización que ya no tiene una política activa */
  public void evict(UUID organizationId) {
    byOrganization.remove(organizationId);
  }

  /** @return la política que rige para la organización de la llamada */
  private SeverityClassifier current() {
    return organization.get().map(byOrganization::get).orElse(fallback.get());
  }

  /** @param result respuesta ya clasificada por el proveedor
   * @return su veredicto, con la severidad de la política vigente */
  @Override
  public ProviderVerdict assess(ClassificationResult result) {
    return current().assess(result);
  }

  /** @param result resultado ya clasificado, o null
   * @return su severidad según la política vigente */
  @Override
  ModerationSeverity severity(ClassificationResult result) {
    return current().severity(result);
  }

  /** @param provider id del proveedor
   * @return sus umbrales vigentes */
  @Override
  public SeverityThresholds thresholdsFor(String provider) {
    return current().thresholdsFor(provider);
  }

  /** @param provider id del proveedor
   * @return su mapa de categorías vigente, o vacío si usa umbrales */
  @Override
  public Optional<Map<String, ModerationSeverity>> categoriesFor(String provider) {
    return current().categoriesFor(provider);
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
