package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import org.springframework.boot.context.properties.ConfigurationProperties;

// Cobertura del camino sin IA (llm.open-answer.coverage.*, registro 2026-11-08).
// - negation: un término negado ("no elimina la redundancia") no cuenta si la
//   respuesta modelo lo afirma; sin valor, apagado.
// - termWeights: con respuesta modelo, cada término pesa por su rareza en la
//   pregunta; sin valor, apagado.
/** @param negation si se mira la negación; sin valor, no
 * @param termWeights si los términos pesan por su rareza; sin valor, no */
@ConfigurationProperties(prefix = "llm.open-answer.coverage")
public record OpenAnswerCoverageProperties(Boolean negation, Boolean termWeights) {

  /** @return si se mira la negación; solo con {@code true} explícito */
  public boolean negates() {
    return Boolean.TRUE.equals(negation);
  }

  /** @return si los términos pesan; solo con {@code true} explícito */
  public boolean weighs() {
    return Boolean.TRUE.equals(termWeights);
  }
}
