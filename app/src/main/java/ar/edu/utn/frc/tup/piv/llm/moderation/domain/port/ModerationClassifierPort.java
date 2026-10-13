package ar.edu.utn.frc.tup.piv.llm.moderation.domain.port;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ProviderConfig;
import java.util.Locale;
import java.util.Optional;

/** Puerto de clasificación de un candidato (EP-08): un adapter por proveedor
 * (omni, safeguard) más los falsos del perfil demo. Sin Spring ni SDK. */
public interface ModerationClassifierPort {

  /** @param request candidato, contexto, curso y rol del emisor
   * @return resultado en formato común (score, flagged, category, provider) */
  ClassificationResult classify(ClassificationRequest request);

  /** Id del proveedor: clave de los umbrales de severidad y del breaker. Un
   * adapter real lo sobrescribe; por defecto es el nombre de la clase.
   * @return id del proveedor */
  default String providerId() {
    return getClass().getSimpleName().toLowerCase(Locale.ROOT);
  }

  /** Con qué responde este proveedor (MOD-H10b): sus respuestas solo se
   * guardan y se reutilizan si es el mismo modelo y la misma configuración.
   * Los grabados no la tienen; los falsos del perfil demo declaran una simulada.
   * @return modelo y huella de configuración, o vacío si no es cacheable */
  default Optional<ProviderConfig> config() {
    return Optional.empty();
  }
}
