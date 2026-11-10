package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.config;

import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ReloadableSeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityThresholds;
import java.util.HashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;

/** Umbrales de severidad por proveedor (H03-02) y categorías del safeguard
 * (H03-03) desde llm.moderation.severity.*. Viven en configuración para que
 * recalibrar (MOD-H05) no requiera redespliegue. */
@Component
@ConfigurationProperties(prefix = "llm.moderation.severity")
public class ModerationSeverityProperties {

  /** Umbrales por id de proveedor ("default" para el resto). */
  private Map<String, SeverityThresholds> providers;
  /** Severidad por categoría, por id de proveedor. */
  private Map<String, Map<String, ModerationSeverity>> categories;

  /** Arranca con mapas vacíos; los completa el binding de Spring. */
  public ModerationSeverityProperties() {
    this.providers = new HashMap<>();
    this.categories = new HashMap<>();
  }

  /** No pensado para extensión.
   * @return umbrales por id de proveedor */
  public Map<String, SeverityThresholds> getProviders() {
    return providers;
  }

  /** No pensado para extensión.
   * @param providersParam umbrales por id de proveedor (null: vacío) */
  public void setProviders(Map<String, SeverityThresholds> providersParam) {
    this.providers = providersParam != null ? providersParam : new HashMap<>();
  }

  /** No pensado para extensión.
   * @return severidad por categoría, por id de proveedor */
  public Map<String, Map<String, ModerationSeverity>> getCategories() {
    return categories;
  }

  /** No pensado para extensión.
   * @param categoriesParam severidad por categoría (null: vacío) */
  public void setCategories(Map<String, Map<String, ModerationSeverity>> categoriesParam) {
    this.categories = categoriesParam != null ? categoriesParam : new HashMap<>();
  }

  /** Arranca con la política de este archivo (la inicial); activar otra la
   * reemplaza sin reiniciar (MOD-H10a). No pensado para extensión.
   * @return clasificador de severidad recargable */
  @Bean
  public ReloadableSeverityClassifier classifier() {
    return new ReloadableSeverityClassifier(new SeverityClassifier(providers, categories),
        OrganizationScopeContext::current);
  }
}
