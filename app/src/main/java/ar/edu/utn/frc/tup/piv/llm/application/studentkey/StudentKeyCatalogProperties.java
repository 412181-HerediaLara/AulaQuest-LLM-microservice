package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** Lista fija de proveedores conocidos del catálogo BYOK
 * ({@code llm.student-keys.catalog.known-providers}), editable sin código. */
@Component
@ConfigurationProperties(prefix = "llm.student-keys.catalog")
public class StudentKeyCatalogProperties {
  /** Proveedores conocidos, en el orden en que se ofrecen. */
  private List<KnownProvider> knownProviders;

  /** Arranca con la lista vacía. */
  public StudentKeyCatalogProperties() {
    this.knownProviders = List.of();
  }

  /** @return los proveedores conocidos */
  public List<KnownProvider> getKnownProviders() {
    return knownProviders;
  }

  /** @param knownProvidersParam los proveedores conocidos */
  public void setKnownProviders(List<KnownProvider> knownProvidersParam) {
    this.knownProviders = knownProvidersParam == null ? List.of() : List.copyOf(knownProvidersParam);
  }

  /** Un proveedor de la lista fija.
   * @param id identificador de la lista
   * @param label nombre para mostrar
   * @param baseUrl URL base compatible con OpenAI */
  public record KnownProvider(String id, String label, String baseUrl) { }
}
