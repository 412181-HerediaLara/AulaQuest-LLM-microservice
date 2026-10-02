package ar.edu.utn.frc.tup.piv.llm.moderation.domain.port;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;

/** Puerto de clasificación de un candidato (EP-08): un adapter por proveedor
 * (omni, Llama Guard) más los falsos del perfil demo. Sin Spring ni SDK. */
public interface ModerationClassifierPort {

  /** @param request candidato, contexto, curso y rol del emisor
   * @return resultado en formato común (score, flagged, category, provider) */
  ClassificationResult classify(ClassificationRequest request);
}
