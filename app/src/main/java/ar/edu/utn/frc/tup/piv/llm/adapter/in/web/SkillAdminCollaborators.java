package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationResourceAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillAuthorizationPort;
import org.springframework.stereotype.Component;

/** @param resourceAuthorization shared authorization policy
 * @param userAdmin Users authority fallback */
@Component
public record SkillAdminCollaborators(
    CalibrationResourceAuthorization resourceAuthorization,
    SkillAuthorizationPort userAdmin) {
}
