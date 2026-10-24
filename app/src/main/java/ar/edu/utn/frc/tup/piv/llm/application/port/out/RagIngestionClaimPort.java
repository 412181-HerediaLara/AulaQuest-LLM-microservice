package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import java.util.Collection;

/** Fencing de la generación reclamada; no confundir RUNNING con propiedad. */
public interface RagIngestionClaimPort {
  /** @param job generación observada
   * @return propiedad vigente, bloqueada hasta el commit de la fase local */
  boolean lockClaim(RagIngestionJob job);

  /** @param job generación observada
   * @return si sigue siendo la misma generación, incluso después de finalizar */
  boolean isCurrentClaim(RagIngestionJob job);

  /** @param job generación que terminó
   * @return permiso para limpiar si no hay otro trabajo activo */
  boolean lockCleanup(RagIngestionJob job);

  /** @param jobs generaciones procesadas por esta instancia */
  void touchClaims(Collection<RagIngestionJob> jobs);
}
