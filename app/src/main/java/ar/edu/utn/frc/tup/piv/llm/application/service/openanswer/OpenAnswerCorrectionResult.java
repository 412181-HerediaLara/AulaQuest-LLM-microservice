package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.CorrectionPath;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.CorrectionVerdict;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.ReferenceKind;

// Resultado de una corrección: lo que se responde y lo que se guarda bajo la
// clave de idempotencia para devolver lo mismo ante un reintento.
/** @param verdict sugerencia de corrección
 * @param path camino que la resolvió
 * @param referenceKind de dónde salió el material
 * @param suspectAnswer si la respuesta parece traer instrucciones a un modelo
 * @param correctorVersion versión de las reglas aplicadas */
public record OpenAnswerCorrectionResult(
    CorrectionVerdict verdict,
    CorrectionPath path,
    ReferenceKind referenceKind,
    boolean suspectAnswer,
    String correctorVersion) { }
