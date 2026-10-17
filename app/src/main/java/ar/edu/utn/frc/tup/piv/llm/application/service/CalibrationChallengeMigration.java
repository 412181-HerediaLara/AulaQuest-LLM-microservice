package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChallengeCalibrationAssignmentPort;
import org.springframework.stereotype.Component;

/** Colaboradores que consumen el token de confirmación y migran a la versión
 * activada las asignaciones calibración↔desafío confirmadas por el docente.
 * @param assignments repositorio de asignaciones calibración↔desafío
 * @param confirmations validador/consumidor del token de confirmación */
@Component
public record CalibrationChallengeMigration(
    ChallengeCalibrationAssignmentPort assignments,
    CalibrationMigrationConfirmation confirmations) { }
