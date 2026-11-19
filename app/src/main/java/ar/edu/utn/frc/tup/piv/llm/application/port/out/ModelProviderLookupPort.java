package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.Optional;
import java.util.UUID;

/** Proveedor público de un despliegue, el mismo que guarda la key del alumno
 * (openai, gemini, anthropic, groq...). */
public interface ModelProviderLookupPort {

  /** @param deploymentId despliegue
   * @return su proveedor público, o vacío si el despliegue no existe */
  Optional<String> providerOf(UUID deploymentId);
}
