package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunTargetsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationEventPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationHierarchyPort;
import org.springframework.stereotype.Component;

/** Colaboradores que fijan la baseline del curso al activar una calibración.
 * @param runs corridas de calibración
 * @param hierarchy persistencia de la baseline del curso
 * @param events publicador del hecho de activación */
@Component
public record CalibrationBaselinePersistence(
    CalibrationRunTargetsPort runs,
    CalibrationHierarchyPort hierarchy,
    CalibrationActivationEventPort events) { }
