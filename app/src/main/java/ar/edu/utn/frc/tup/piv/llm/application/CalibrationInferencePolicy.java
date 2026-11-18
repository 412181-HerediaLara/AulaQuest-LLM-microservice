package ar.edu.utn.frc.tup.piv.llm.application;

import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationRepetitionProperties;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationModelCapabilities;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Policy is capability-driven; it never branches on a provider name. */
@Component
public class CalibrationInferencePolicy {
  /** Tope de salida aplicado por esta política. */
  private final int maxOutputTokens;
  /** Esfuerzo de razonamiento de la calibración; {@code null}: no se manda. */
  private final String reasoningEffort;

  /** Crea la política con el tope de salida propio de la calibración
   * ({@code llm.calibration.max-output-tokens}), separado del del evaluador de
   * intentos: los modelos de razonamiento gastan parte del tope pensando y con
   * 2048 se cortaron por longitud 13 de 800 llamadas.
   * @param repetitionProperties propiedades de calibración con el tope de salida */
  public CalibrationInferencePolicy(CalibrationRepetitionProperties repetitionProperties) {
    this.maxOutputTokens = repetitionProperties.maxOutputTokens();
    this.reasoningEffort = repetitionProperties.reasoningEffort();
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
            maxOutputTokens,
            reasoningEffort);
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
