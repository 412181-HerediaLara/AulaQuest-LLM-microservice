package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Regeneraciones de un caso de la propuesta asistida cuyo ensayo quedó fuera
 * de la tolerancia (`llm.golden-set-proposal`).
 * @param maxRegenerations veces que se regenera un caso, de 0 a 5 (0 apaga) */
@ConfigurationProperties(prefix = "llm.golden-set-proposal")
public record GoldenSetProposalProperties(@DefaultValue("2") int maxRegenerations) {
  /** Regeneraciones por defecto. */
  public static final int DEFAULT_REGENERATIONS = 2;
  /** Tope permitido de regeneraciones. */
  public static final int MAX_ALLOWED = 5;

  /** Rechaza valores fuera de 0 a 5. */
  public GoldenSetProposalProperties {
    if (maxRegenerations < 0 || maxRegenerations > MAX_ALLOWED) {
      throw new IllegalArgumentException("llm.golden-set-proposal.max-regenerations debe estar entre 0 y 5");
    }
  }

  /** @return propiedades con las regeneraciones por defecto */
  public static GoldenSetProposalProperties defaults() {
    return new GoldenSetProposalProperties(DEFAULT_REGENERATIONS);
  }
}
