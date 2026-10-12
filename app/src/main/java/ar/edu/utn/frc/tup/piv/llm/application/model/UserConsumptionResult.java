package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.util.Map;
import java.util.UUID;

/** Consumo por usuario con la bolsa de cada curso que aparece en la pagina.
 * @param page filas de la pagina y total
 * @param pools bolsa de cada curso de la pagina, en orden de aparicion */
public record UserConsumptionResult(UserConsumptionPage page, Map<UUID, CoursePool> pools) { }
