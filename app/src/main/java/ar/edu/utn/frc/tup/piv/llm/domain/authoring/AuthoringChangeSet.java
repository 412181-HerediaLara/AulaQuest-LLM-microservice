package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import java.util.List;
import java.util.UUID;

/** ChangeSet validado que LLM devuelve a Prácticos.
 * @param schemaVersion versión del contrato, exactamente 1
 * @param requestId UUID durable del pedido en LLM
 * @param courseCohortId cohorte del pedido
 * @param challengeId desafío del pedido
 * @param baseRevision revisión del repositorio vista al pedir
 * @param snapshotSha256 hash del manifiesto enviado
 * @param summary resumen legible de la propuesta
 * @param operations cambios de archivos */
public record AuthoringChangeSet(
    int schemaVersion,
    UUID requestId,
    UUID courseCohortId,
    UUID challengeId,
    String baseRevision,
    String snapshotSha256,
    String summary,
    List<AuthoringOperation> operations) { }
