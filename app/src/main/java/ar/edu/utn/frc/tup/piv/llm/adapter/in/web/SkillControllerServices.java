package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillCatalogQueryService;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillCloneService;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillContextBudgetService;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillTagService;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillVisibilityService;
import org.springframework.stereotype.Component;

/** Groups application services used by the versioned skills HTTP adapter.
 * @param catalog catalog service
 * @param cloneService clone service
 * @param tags tag service
 * @param visibility visibility service
 * @param budget budget service */
@Component
public record SkillControllerServices(
    SkillCatalogQueryService catalog,
    SkillCloneService cloneService,
    SkillTagService tags,
    SkillVisibilityService visibility,
    SkillContextBudgetService budget) {
}
