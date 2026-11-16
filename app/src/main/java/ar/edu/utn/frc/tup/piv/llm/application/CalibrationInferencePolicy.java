package ar.edu.utn.frc.tup.piv.llm.application;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationModelCapabilities;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Policy is capability-driven; it never branches on a provider name. */
@Component
public class CalibrationInferencePolicy {
  /** Tope de salida aplicado por esta política. */
  private final int maxOutputTokens;

  /** Crea la política con el tope de salida del evaluador: la calibración y el
   * uso real tienen que cortar el JSON en el mismo punto, o un modelo de
   * razonamiento puede reprobar la calibración y responder bien en producción.
   * @param maxOutputTokensParam tope de tokens de salida del evaluador */
  public CalibrationInferencePolicy(
      @Value("${llm.evaluation.max-output-tokens:2048}") int maxOutputTokensParam) {
    this.maxOutputTokens = maxOutputTokensParam;
  }

  /** Arma settings de inferencia activando cada parámetro solo si el
   * proveedor lo soporta según sus {@code capabilities}. La salida JSON
   * estructurada se pide solo si el modelo la admite; si no, queda en false.
   * @param capabilities capacidades declaradas del proveedor/modelo
   * @param seed semilla determinística, usada solo si el proveedor la soporta
   * @return settings efectivos junto con las capacidades que los originaron */
  public EffectiveSettings resolve(CalibrationModelCapabilities capabilities, long seed) {
    var settings =
        new InferenceSettings(
            "v2",
            capabilities.inference().temperature() ? 0d : null,
            capabilities.inference().topP() ? 1d : null,
            null,
            capabilities.inference().seed() ? seed : null,
            capabilities.features() != null && capabilities.features().structuredJson(),
            maxOutputTokens);
    return new EffectiveSettings(settings, capabilities);
  }

  /** Resultado de {@link #resolve}: settings efectivamente aplicados junto
   * con las capacidades del proveedor que los determinaron.
   * @param settings settings de inferencia resueltos
   * @param capabilities capacidades del proveedor usadas para resolverlos */
  public record EffectiveSettings(
      InferenceSettings settings, CalibrationModelCapabilities capabilities) {
    /** Vista plana e inmutable de los settings y capacidades, con claves
     * estables para logging/auditoría, independientes de los nombres de
     * campo del record.
     * @return vista inmutable de los settings y las capacidades */
    public Map<String, Object> auditView() {
      var values = new LinkedHashMap<String, Object>();
      values.put("version", settings.policyVersion());
      values.put("temperature", settings.temperature());
      values.put("topP", settings.topP());
      values.put("topK", settings.topK());
      values.put("seed", settings.seed());
      values.put("structuredJson", settings.structuredJson());
      values.put("maxOutputTokens", settings.maxOutputTokens());
      values.put("capabilities", capabilities);
      return java.util.Collections.unmodifiableMap(values);
    }
  }
}
