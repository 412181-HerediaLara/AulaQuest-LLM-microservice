package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Proveedores admitidos para la key del alumno y versión vigente del
 * consentimiento. La lista permitida está en el código: la configuración solo
 * puede achicarla, nunca agregarle un proveedor (Anthropic no se admite). */
@Component
public class StudentKeyCatalog {
  /** URL de OpenAI que fija el servidor; el alumno no la elige. */
  public static final String OPENAI_BASE_URL = "https://api.openai.com/v1";

  /** Proveedores que el código permite, en orden de presentación. */
  private static final List<StudentKeyProvider> ALLOWED = List.of(
      new StudentKeyProvider("openai", "OpenAI", "openai-compatible", Map.of("baseUrl", OPENAI_BASE_URL),
          "sk-", 20, 256, List.of("api.openai.com")),
      new StudentKeyProvider("gemini", "Google Gemini", "gemini", Map.of(),
          "AIza", 20, 256, List.of("generativelanguage.googleapis.com")));

  /** Los permitidos que además están configurados. */
  private final List<StudentKeyProvider> admittedProviders;

  /** Versión del consentimiento que el alumno debe aceptar. */
  private final String currentConsent;

  /** @param admittedParam proveedores configurados, separados por coma
   * @param consentVersionParam versión vigente del consentimiento */
  public StudentKeyCatalog(
      @Value("${llm.student-keys.admitted-providers:openai}") String admittedParam,
      @Value("${llm.student-keys.consent-version:byok-v1}") String consentVersionParam) {
    Set<String> configured = Arrays.stream(admittedParam.split(","))
        .map(value -> value.trim().toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
    this.admittedProviders = ALLOWED.stream().filter(provider -> configured.contains(provider.id())).toList();
    this.currentConsent = consentVersionParam;
  }

  /** @return los proveedores admitidos, en orden de presentación */
  public List<StudentKeyProvider> admitted() {
    return admittedProviders;
  }

  /** @return versión vigente del consentimiento */
  public String consentVersion() {
    return currentConsent;
  }

  /** @param id nombre público del proveedor
   * @return el proveedor, si está admitido */
  public Optional<StudentKeyProvider> find(String id) {
    String wanted = id == null ? "" : id.trim().toLowerCase(Locale.ROOT);
    return admittedProviders.stream().filter(provider -> provider.id().equals(wanted)).findFirst();
  }

  /** @param id nombre público del proveedor
   * @return el proveedor admitido
   * @throws ResourceNotFoundException si no está admitido (404) */
  public StudentKeyProvider require(String id) {
    return find(id).orElseThrow(() -> new ResourceNotFoundException("El proveedor no está disponible"));
  }

  /** @return los nombres públicos de los proveedores admitidos */
  public List<String> admittedIds() {
    return admittedProviders.stream().map(StudentKeyProvider::id).toList();
  }
}
