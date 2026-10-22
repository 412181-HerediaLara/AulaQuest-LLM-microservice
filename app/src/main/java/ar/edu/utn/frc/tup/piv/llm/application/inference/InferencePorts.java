package ar.edu.utn.frc.tup.piv.llm.application.inference;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceOperationRepository;

/** Puertos que necesita la ejecución de una inferencia.
 * @param operations operaciones guardadas
 * @param modes modo de IA del curso
 * @param budget bolsa de presupuesto
 * @param model modelo del evaluador de prácticos */
public record InferencePorts(InferenceOperationRepository operations, CourseAiModePort modes,
    InferenceBudgetPort budget, InferenceModelPort model) { }
