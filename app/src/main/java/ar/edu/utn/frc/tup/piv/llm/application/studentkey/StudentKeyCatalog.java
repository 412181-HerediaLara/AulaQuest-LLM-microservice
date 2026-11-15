package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Proveedores admitidos para la key del alumno y versión vigente del
 * consentimiento. La lista permitida está en el código: la configuración solo
 * puede achicarla, nunca agregarle un proveedor (Anthropic no se admite). */
@Component
public class StudentKeyCatalog {
  /** URL de OpenAI que fija el servidor; el alumno no la elige. */
  public static final String OPENAI_BASE_URL = "https://api.openai.com/v1";
  /** Nombre público del proveedor de la cuenta de ChatGPT. */
  public static final String CHATGPT_CODEX = "chatgpt-codex";
  /** URL de inferencia de Codex que fija el servidor. */
  public static final String CHATGPT_CODEX_BASE_URL = "https://chatgpt.com/backend-api/codex";
  /** Origen que el servidor declara en la integración con Codex. */
  public static final String CHATGPT_CODEX_ORIGINATOR = "tpi-llm";
  /** Host de la integración con Codex. */
  private static final String CHATGPT_CODEX_HOST = "chatgpt.com";
  /** Largo de key que no aplica: la cuenta de ChatGPT no usa API key. */
  private static final int NO_KEY_LENGTH = 0;
  /** Largo mínimo de una API key. */
  private static final int MIN_KEY_LENGTH = 20;
  /** Largo máximo de una API key. */
  private static final int MAX_KEY_LENGTH = 256;

  /** Los permitidos que además están configurados. */
  private final List<StudentKeyProvider> admittedProviders;

  /** Versión del consentimiento que el alumno debe aceptar. */
  private final String currentConsent;

  /** Catálogo para pruebas y para código que no necesita la configuración de
   * la cuenta de ChatGPT.
   * @param admittedParam proveedores configurados, separados por coma
   * @param consentVersionParam versión vigente del consentimiento */
  public StudentKeyCatalog(
      @Value("${llm.student-keys.admitted-providers:openai}") String admittedParam,
      @Value("${llm.student-keys.consent-version:byok-v1}") String consentVersionParam) {
    this(admittedParam, consentVersionParam, CHATGPT_CODEX_BASE_URL, CHATGPT_CODEX_ORIGINATOR);
  }

  /** @param admittedParam proveedores configurados, separados por coma
   * @param consentVersionParam versión vigente del consentimiento
   * @param codexBaseUrl URL de inferencia de Codex
   * @param codexOriginator origen declarado para Codex */
  @Autowired
  public StudentKeyCatalog(
      @Value("${llm.student-keys.admitted-providers:openai}") String admittedParam,
      @Value("${llm.student-keys.consent-version:byok-v1}") String consentVersionParam,
      @Value("${llm.chatgpt-codex.base-url:" + CHATGPT_CODEX_BASE_URL + "}") String codexBaseUrl,
      @Value("${llm.chatgpt-codex.originator:" + CHATGPT_CODEX_ORIGINATOR + "}") String codexOriginator) {
    Set<String> configured = Arrays.stream(admittedParam.split(","))
        .map(value -> value.trim().toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
    this.admittedProviders = allowed(codexBaseUrl, codexOriginator).stream()
        .filter(provider -> configured.contains(provider.id())).toList();
    this.currentConsent = consentVersionParam;
  }

  private static List<StudentKeyProvider> allowed(String codexBaseUrl, String codexOriginator) {
    return List.of(
        new StudentKeyProvider("openai", "OpenAI", "openai-compatible", Map.of("baseUrl", OPENAI_BASE_URL),
            "sk-", MIN_KEY_LENGTH, MAX_KEY_LENGTH, List.of("api.openai.com")),
        new StudentKeyProvider("gemini", "Google Gemini", "gemini", Map.of(),
            "AIza", MIN_KEY_LENGTH, MAX_KEY_LENGTH, List.of("generativelanguage.googleapis.com")),
        new StudentKeyProvider(CHATGPT_CODEX, "ChatGPT (Codex)", CHATGPT_CODEX,
            Map.of("baseUrl", codexBaseUrl, "originator", codexOriginator), "",
            NO_KEY_LENGTH, NO_KEY_LENGTH, List.of(CHATGPT_CODEX_HOST)));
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
