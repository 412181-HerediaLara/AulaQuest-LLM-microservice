package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric;

/** Dimensión de una rúbrica por HTTP: estándar (enum) o de clave libre. */
public sealed interface RubricDimensionView
    permits RubricDimensionDto, RubricCustomDimensionDto { }
