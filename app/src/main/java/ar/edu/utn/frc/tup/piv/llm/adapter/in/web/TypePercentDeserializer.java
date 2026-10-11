package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionType;

/** Porcentaje por tipo de pregunta, con la clave en mayúscula o en snake_case. */
public final class TypePercentDeserializer extends EnumPercentDeserializer<QuestionType> {

  /** Crea el deserializador de tipos de pregunta. */
  public TypePercentDeserializer() {
    super(QuestionType.class);
  }
}
