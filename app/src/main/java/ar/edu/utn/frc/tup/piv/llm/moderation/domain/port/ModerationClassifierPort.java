package ar.edu.utn.frc.tup.piv.llm.moderation.domain.port;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import java.util.Locale;

/** Puerto de clasificación de un candidato (EP-08): un adapter por proveedor
 * (omni, Llama Guard) más los falsos del perfil demo. Sin Spring ni SDK. */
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
}
