package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/**
 * Diagnóstico granular de fallo de indexación de material para
 * retroalimentación al docente en Cursos (SDD 11 / HU #3964).
 *
 * @param reason motivo contractual agregado ("INVALID_FILE", etc.)
 * @param subReason sub-código específico ("DOCUMENT_PASSWORD_PROTECTED", etc.)
 * @param humanHint mensaje explicativo en lenguaje natural para el docente
 */
public record MaterialFailureDiagnostic(
    String reason,
    String subReason,
    String humanHint) {
}

