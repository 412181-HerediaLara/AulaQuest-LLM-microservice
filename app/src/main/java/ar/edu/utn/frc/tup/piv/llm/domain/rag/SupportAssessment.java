package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.List;

/** Resultado de {@link SupportPolicy#evaluate}: o el material respalda la
 * respuesta (con la evidencia que lo hace), o no alcanza y el asistente debe
 * abstenerse (LLM-EP09-H04). Sellado para que quien lo consuma use un
 * {@code switch} exhaustivo y no pueda olvidar el caso de abstención. */
public sealed interface SupportAssessment
    permits SupportAssessment.Supported, SupportAssessment.InsufficientSupport {

  /** @return {@code true} si el material respalda la respuesta */
  boolean supported();

  /** El material respalda la respuesta.
   * @param evidence fragmentos que superan el umbral, de mayor a menor puntaje */
  record Supported(List<DocumentChunk> evidence) implements SupportAssessment {
    /** Copia defensivamente {@code evidence} a una lista inmutable. */
    public Supported {
      evidence = List.copyOf(evidence);
    }

    /** @return siempre {@code true} */
    @Override
    public boolean supported() {
      return true;
    }
  }

  /** Los fragmentos recuperados no alcanzan: corresponde abstenerse.
   * @param supportingChunks fragmentos que sí superaron el umbral (puede ser 0)
   * @param requiredChunks mínimo que exige la política */
  record InsufficientSupport(int supportingChunks, int requiredChunks)
      implements SupportAssessment {
    /** @return siempre {@code false} */
    @Override
    public boolean supported() {
      return false;
    }
  }
}
