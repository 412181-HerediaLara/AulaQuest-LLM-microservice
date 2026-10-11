package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.domain.generator.Difficulty;

/** Porcentaje por dificultad, con la clave en mayúscula o en snake_case. */
public final class DifficultyPercentDeserializer extends EnumPercentDeserializer<Difficulty> {

  /** Crea el deserializador de dificultades. */
  public DifficultyPercentDeserializer() {
    super(Difficulty.class);
  }
}
