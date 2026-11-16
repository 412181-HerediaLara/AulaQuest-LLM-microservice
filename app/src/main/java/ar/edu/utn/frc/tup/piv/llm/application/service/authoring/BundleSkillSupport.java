package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.port.in.SkillManagementUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort;
import org.springframework.stereotype.Component;

/**
 * Colaboradores de skills del alta de un bundle.
 *
 * @param skills alta de skills en línea
 * @param versions versiones de skills del catálogo
 */
@Component
public record BundleSkillSupport(SkillManagementUseCase skills, SkillVersionPort versions) { }
