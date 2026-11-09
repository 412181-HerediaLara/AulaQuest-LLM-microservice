package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Ajustes del chat de ayuda.
 * @param maxAnswerChars largo máximo de una respuesta
 * @param similarityThreshold umbral de similitud
 * @param topK cantidad de bloques recuperados
 */
@Component
public record HelpChatSettings(
    @Value("${llm.help.chat.max-answer-chars:600}") int maxAnswerChars,
    @Value("${llm.help.chat.similarity-threshold:0.35}") double similarityThreshold,
    @Value("${llm.help.chat.top-k:10}") int topK) {
}
