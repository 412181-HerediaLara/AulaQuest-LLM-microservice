package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import ar.edu.utn.frc.tup.piv.llm.application.functiongate.FunctionGate;
import org.springframework.stereotype.Component;

/** Lo que decide si un nivel admite la key del alumno: el estado efectivo de
 * cada función y el interruptor de la organización.
 * @param gate estado efectivo de cada función
 * @param settings interruptor de las keys de alumnos de la organización */
@Component
public record StudentKeyAvailability(FunctionGate gate, StudentKeySettingsService settings) { }
