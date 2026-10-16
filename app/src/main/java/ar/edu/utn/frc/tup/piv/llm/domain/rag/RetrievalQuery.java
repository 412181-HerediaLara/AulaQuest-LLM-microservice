package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Consulta de recuperación unificada (LLM-EP09-H10, T8): texto de la pregunta
 * y, en modo CON IA, su vector; {@code vector == null} ⇒ recuperación léxica.
 * @param text texto de la pregunta del alumno
 * @param vector embedding de la pregunta, o {@code null} en modo SIN IA
 * @param topK cantidad máxima de fragmentos a recuperar */
public record RetrievalQuery(String text, float[] vector, int topK) { }
