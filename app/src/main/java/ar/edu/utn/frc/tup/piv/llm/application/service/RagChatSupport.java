package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import java.util.stream.Collectors;

/** Helpers puros del chat RAG (hash de idempotencia, lectura de prompts, parseo
 * de la respuesta idempotente y armado de consultas de revisión), extraídos de
 * {@link RagChatService} para mantenerlo acotado. */
final class RagChatSupport {

  private RagChatSupport() { }

  /** @param request consulta del alumno
   * @return el hash canónico usado para la idempotencia */
  static String hash(RagChatService.Request request) {
    try {
      var digest = MessageDigest.getInstance("SHA-256");
      String docIds =
          request.documentIds() == null
              ? ""
              : request.documentIds().stream()
                  .map(UUID::toString)
                  .sorted()
                  .collect(Collectors.joining(","));
      String canonical =
          request.courseCohortId()
              + "|"
              + request.learnerId()
              + "|"
              + docIds
              + "|"
              + request.pregunta()
              + "|"
              + request.conversacionId();
      return HexFormat.of().formatHex(digest.digest(canonical.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException(exception);
    }
  }

  /** @param mapper mapper Jackson configurado
   * @param node respuesta idempotente persistida
   * @return la respuesta del chat RAG reconstruida */
  static RagChatService.Response parse(ObjectMapper mapper, JsonNode node) {
    try {
      return mapper.treeToValue(node, RagChatService.Response.class);
    } catch (Exception exception) {
      throw new IllegalStateException(
          "No se pudo leer la respuesta idempotente del chat RAG", exception);
    }
  }

  /** @param file archivo de prompt dentro de {@code prompts/tutor-rag/}
   * @return su contenido, o vacío si no existe */
  static String readPrompt(String file) {
    try (InputStream in =
        Thread.currentThread()
            .getContextClassLoader()
            .getResourceAsStream("prompts/tutor-rag/" + file)) {
      if (in == null) {
        return "";
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (Exception exception) {
      return "";
    }
  }

  /** @param estado estado de la respuesta
   * @param fuentes cantidad de fuentes autorizadas
   * @return el mensaje de validación del contrato, o {@code null} */
  static String validationMessage(String estado, int fuentes) {
    if (RagChatService.ESTADO_OK.equals(estado)) {
      return String.format("Respuesta generada a partir de %d fuente(s) seleccionada(s).", fuentes);
    }
    return RagChatService.ESTADO_CITA_INVALIDA.equals(estado)
        ? "La respuesta citaba fuentes o páginas que no estaban entre los fragmentos recuperados."
        : null;
  }

  /** @param request consulta del alumno
   * @param actor identidad y correlación de quien consulta
   * @return la consulta de revisión con cohorte y correlación */
  static RagAnswerReview.Consulta consulta(RagChatService.Request request, CallerIdentity actor) {
    return new RagAnswerReview.Consulta(request.courseCohortId(), actor);
  }
}
