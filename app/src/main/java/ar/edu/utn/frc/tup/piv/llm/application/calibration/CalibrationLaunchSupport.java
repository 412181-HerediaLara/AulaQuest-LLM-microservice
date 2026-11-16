package ar.edu.utn.frc.tup.piv.llm.application.calibration;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationLaunchPort;
import ar.edu.utn.frc.tup.piv.llm.application.skill.CalibrationSkillProfileSnapshotService;
import org.springframework.stereotype.Component;

/**
 * Colaboradores del lanzamiento de una corrida desde un borrador.
 *
 * @param skillProfileSnapshots captura del perfil efectivo de skills
 * @param launches publicación de la rúbrica y el golden set del borrador
 */
@Component
public record CalibrationLaunchSupport(
    CalibrationSkillProfileSnapshotService skillProfileSnapshots,
    CalibrationLaunchPort launches) { }
