package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Fuente de la {@link SupportPolicy} vigente. Se consulta en cada pregunta
 * para que un cambio del ADMIN aplique sin redeploy (LLM-EP09-H04). */
public interface SupportPolicyPort {
  /** @return la política de respaldo vigente */
  SupportPolicy current();
}
