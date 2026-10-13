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

  /** @param policy nueva política (sus invariantes ya las validó el dominio)
   * @param excludeSuspectChunks si se excluyen del contexto los fragmentos
   *     marcados (#3960); {@code null} conserva el valor vigente
   * @param actor ADMIN que la cambia
   * @return la política aplicada */
  public RagSupportSettings replace(
      SupportPolicy policy, Boolean excludeSuspectChunks, CallerIdentity actor) {
    boolean exclude =
        excludeSuspectChunks != null
            ? excludeSuspectChunks
            : settings.settings().excludeSuspectChunks();
    settings.update(policy, exclude, actor);
    return settings.settings();
  }
}
