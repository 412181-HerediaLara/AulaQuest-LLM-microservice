package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import org.springframework.boot.context.properties.ConfigurationProperties;

// Idioma del camino sin IA (llm.open-answer.language.*, registro 2026-11-07).
// - detect: si se detecta el idioma de la pregunta y de la respuesta (es, en,
//   pt) para usar sus palabras vacías; sin valor, apagado: todo en español.
/** @param detect si se detecta el idioma; sin valor, no */
@ConfigurationProperties(prefix = "llm.open-answer.language")
public record OpenAnswerLanguageProperties(Boolean detect) {

  /** @return si se detecta el idioma; solo con {@code true} explícito */
  public boolean detects() {
    return Boolean.TRUE.equals(detect);
  }
}
