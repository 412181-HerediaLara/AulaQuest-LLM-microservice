package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import java.time.OffsetDateTime;
import java.util.UUID;

/** Parámetros de respaldo del RAG editables por ADMIN (LLM-EP09-H04, #3955),
 * con quién y cuándo los cambió. */
public interface RagSupportSettingsPort {
  /** @return los parámetros vigentes */
  RagSupportSettings settings();

  /** @param policy política ya validada por el dominio
   * @param actor identidad del ADMIN que la cambia */
  void update(SupportPolicy policy, CallerIdentity actor);

  /** @param policy parámetros vigentes
   * @param updatedAt último cambio
   * @param updatedBy ADMIN que hizo el último cambio, o {@code null} si son los
   *     valores iniciales */
  record RagSupportSettings(SupportPolicy policy, OffsetDateTime updatedAt, UUID updatedBy) { }
}
