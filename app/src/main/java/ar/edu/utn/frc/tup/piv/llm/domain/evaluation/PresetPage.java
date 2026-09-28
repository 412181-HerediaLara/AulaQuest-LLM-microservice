package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

import java.util.List;

/** Página de plantillas comunitarias visibles para el llamador.
 * @param items plantillas de la página
 * @param total total de plantillas visibles
 * @param page número de página (desde 0)
 * @param size tamaño de página */
public record PresetPage(List<PresetSummary> items, int total, int page, int size) { }
