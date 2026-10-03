package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagSupportSettingsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagSupportSettingsPort.RagSupportSettings;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import org.springframework.stereotype.Service;

/** Consulta y reemplazo de la política de respaldo del RAG (#3955). Las
 * invariantes las valida {@link SupportPolicy}; acá solo se orquesta. */
@Service
public class RagSupportPolicyService {
  /** Persistencia de los parámetros. */
  private final RagSupportSettingsPort settings;

  /** @param settingsParam persistencia de los parámetros */
  public RagSupportPolicyService(RagSupportSettingsPort settingsParam) {
    this.settings = settingsParam;
  }

  /** @return la política vigente y quién la cambió por última vez */
  public RagSupportSettings current() {
    return settings.settings();
  }

  /** @param minScore similitud coseno mínima
   * @param topK fragmentos considerados
   * @param minChunks fragmentos sobre el umbral requeridos
   * @param actor ADMIN que la cambia
   * @return la política aplicada
   * @throws IllegalArgumentException si los valores violan las invariantes */
  public RagSupportSettings replace(
      double minScore, int topK, int minChunks, CallerIdentity actor) {
    settings.update(new SupportPolicy(minScore, topK, minChunks), actor);
    return settings.settings();
  }
}
