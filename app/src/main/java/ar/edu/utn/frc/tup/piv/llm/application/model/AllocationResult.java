package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.util.List;

/** Resultado de un reparto: los alumnos tocados y la bolsa resultante.
 * @param students alumnos del pedido, en el orden recibido
 * @param pool bolsa del curso despues del reparto */
public record AllocationResult(List<StudentBudgetView> students, CoursePool pool) { }
