package ar.edu.utn.frc.tup.piv.llm.shadow.application;

import ar.edu.utn.frc.tup.piv.llm.shadow.domain.ShadowRun;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;

/** De dónde salen las transcripciones que se reproducen. Una implementación por
 * {@link ShadowRun.Source}. */
public interface ShadowSampleSource {
  /** @return el {@link ShadowRun.Source} que esta implementación provee */
  ShadowRun.Source source();

  /** Hasta {@code run.sampleSize()} muestras. Sin anonimizar: el runner lo hace
   * antes de enviarlas al proveedor.
   * @param run corrida para la que se muestrean transcripciones
   * @return hasta {@code run.sampleSize()} muestras de esta fuente */
  List<Sample> load(ShadowRun run);

  /** {@code humanScores} es nulo si la fuente no tiene nota humana.
   * @param sourceRef referencia a la transcripción de origen
   * @param transcript transcripción de la conversación, sin anonimizar
   * @param challengeContext contexto del desafío/consigna asociado
   * @param humanScores score de referencia humana, o {@code null} si no hay */
  record Sample(
      String sourceRef, JsonNode transcript, JsonNode challengeContext, JsonNode humanScores) { }
}
