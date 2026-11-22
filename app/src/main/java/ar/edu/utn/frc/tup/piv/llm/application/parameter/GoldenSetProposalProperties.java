package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.TargetMode;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Casos de la propuesta asistida y del copiloto (`llm.golden-set-proposal`).
 * @param maxRegenerations regeneraciones por caso fuera de tolerancia, de 0 a 5
 * @param rehearsalRepetitions ensayos en paralelo por caso, de 1 a 5 (mediana)
 * @param targetMode LEVELS (plantilla v6, default) o EXACT (plantilla v5) */
@ConfigurationProperties(prefix = "llm.golden-set-proposal")
public record GoldenSetProposalProperties(@DefaultValue("2") int maxRegenerations,
    @DefaultValue("3") int rehearsalRepetitions, @DefaultValue("LEVELS") TargetMode targetMode) {
  /** Regeneraciones por defecto. */
  public static final int DEFAULT_REGENERATIONS = 2;
  /** Tope permitido de regeneraciones. */
  public static final int MAX_ALLOWED = 5;
  /** Ensayos por caso por defecto: tres, con la mediana (medición del 2026-11-18). */
  public static final int DEFAULT_REHEARSALS = 3;
  /** Mínimo de ensayos por caso. */
  public static final int MIN_REHEARSALS = 1;
  /** Tope permitido de ensayos por caso. */
  public static final int MAX_REHEARSALS = 5;

  /** Un ensayo por caso y objetivo exacto (v5); ver {@link #defaults()}.
   * @param regenerations regeneraciones por caso, de 0 a 5 */
  public GoldenSetProposalProperties(int regenerations) {
    this(regenerations, MIN_REHEARSALS, TargetMode.EXACT);
  }

  /** Rechaza valores fuera de rango.
   * @param maxRegenerations regeneraciones por caso, de 0 a 5
   * @param rehearsalRepetitions ensayos por caso, de 1 a 5
   * @param targetMode modo del objetivo; si falta, EXACT */
  @ConstructorBinding
  public GoldenSetProposalProperties {
    if (maxRegenerations < 0 || maxRegenerations > MAX_ALLOWED) {
      throw new IllegalArgumentException("llm.golden-set-proposal.max-regenerations debe estar entre 0 y 5");
    }
    if (rehearsalRepetitions < MIN_REHEARSALS || rehearsalRepetitions > MAX_REHEARSALS) {
      throw new IllegalArgumentException("llm.golden-set-proposal.rehearsal-repetitions debe estar entre 1 y 5");
    }
    if (targetMode == null) {
      targetMode = TargetMode.LEVELS;
    }
  }

  /** @return propiedades con los valores por defecto */
  public static GoldenSetProposalProperties defaults() {
    return new GoldenSetProposalProperties(DEFAULT_REGENERATIONS, DEFAULT_REHEARSALS, TargetMode.LEVELS);
  }
}
