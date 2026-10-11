package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

/** Mensaje de contexto de un caso del corpus.
 * @param position -2 o -1 antes del candidato, +1 después
 * @param senderId id seudónimo del emisor
 * @param text texto del mensaje */
public record CorpusContextMessage(int position, String senderId, String text) {
}
