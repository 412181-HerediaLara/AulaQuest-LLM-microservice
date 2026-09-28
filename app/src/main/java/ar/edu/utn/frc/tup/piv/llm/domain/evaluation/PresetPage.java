package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

import java.util.List;

/** @param items preset items.
 * @param total total count.
 * @param page page number.
 * @param size page size. */
public record PresetPage(
    List<PresetSummary> items,
    int total,
    int page,
    int size
) {
}
