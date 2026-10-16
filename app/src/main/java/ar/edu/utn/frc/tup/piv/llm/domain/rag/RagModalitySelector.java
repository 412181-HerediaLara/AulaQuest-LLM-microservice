package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Fuente de la {@link RagModality} vigente (LLM-EP09-H10, tarea T9). Se
 * consulta en cada pregunta para que un cambio de configuración conmute la
 * modalidad sin redeploy. */
@FunctionalInterface
public interface RagModalitySelector {
  /** @return la modalidad de recuperación vigente */
  RagModality selected();

  /** @return si el camino CON IA degrada a SIN IA ante un fallo del proveedor
   *     (cuota, red o breaker). Por defecto no degrada. */
  default boolean fallbackEnabled() {
    return false;
  }
}
