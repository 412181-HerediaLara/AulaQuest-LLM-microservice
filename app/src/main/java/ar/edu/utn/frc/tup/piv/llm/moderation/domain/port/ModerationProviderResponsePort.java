package ar.edu.utn.frc.tup.piv.llm.moderation.domain.port;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ProviderConfig;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.StoredProviderResponse;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;

/** Respuestas crudas de los proveedores sobre los textos del corpus
 * (MOD-H10b). Lo guardado no se pisa ni se borra y nunca lleva texto: la
 * clave es la huella SHA-256 de lo que recibió el proveedor. */
public interface ModerationProviderResponsePort {

  /** @param contentHash huella del texto que recibió el proveedor
   * @param config con qué respondió
   * @param result lo que dijo
   * @return true si la guardó, false si ya había una para esa clave */
  boolean save(String contentHash, ProviderConfig config, ClassificationResult result);

  /** @param contentHash huella del texto que recibió el proveedor
   * @param config con qué respondió
   * @return la respuesta guardada, si hay */
  Optional<StoredProviderResponse> find(String contentHash, ProviderConfig config);

  /** @param contentHashes huellas pedidas
   * @param config con qué respondió
   * @return las que ya están guardadas, por huella; las que faltan no figuran */
  Map<String, StoredProviderResponse> findAll(
      Collection<String> contentHashes, ProviderConfig config);
}
