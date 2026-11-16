package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.exception.IdempotencyKeyReusedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuthoringJobStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJob;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Encola los trabajos del asistente del evaluador del tutor y los devuelve
 * por id. El modelo corre después, en el worker: el API Gateway corta a los
 * 3 s. La entrada ya llega validada; un curso sin IA se rechaza acá, sin gasto.
 */
@Service
public class EvaluatorAuthoringService {

  /** Cola y guardado de los trabajos. */
  private final AuthoringJobStore store;
  /** Serializa la entrada. */
  private final ObjectMapper mapper;
  /** Verifica que el curso use IA. */
  private final CourseAiGuard guard;

  /** @param storeParam trabajos del asistente
   * @param mapperParam serializador JSON
   * @param guardParam guarda del modo de IA del curso */
  public EvaluatorAuthoringService(AuthoringJobStore storeParam, ObjectMapper mapperParam, CourseAiGuard guardParam) {
    this.store = storeParam;
    this.mapper = mapperParam;
    this.guard = guardParam;
  }

  /** Encola un trabajo; la misma clave y entrada devuelven el mismo.
   * @param request curso, tipo, entrada y clave
   * @param actor quien lo pide
   * @return el trabajo encolado
   * @throws IdempotencyKeyReusedException si la clave ya se usó con otra entrada */
  public AuthoringJob submit(Submission request, CallerIdentity actor) {
    guard.requireCalibration(request.courseCohortId(), request.domain());
    String input = write(request.input());
    UUID key = request.idempotencyKey() == null ? UUID.randomUUID() : request.idempotencyKey();
    var owner = new AuthoringJob.Owner(request.courseCohortId(), actor.delegatedUserId());
    var enqueued = store.enqueue(new AuthoringJobStore.NewJob(owner, request.kind(), input, key, sha256(input),
        new AuthoringJobStore.Trace(actor.requestId(), actor.traceparent())));
    if (!enqueued.sameRequest()) {
      throw new IdempotencyKeyReusedException();
    }
    var job = store.find(request.courseCohortId(), request.kind(), enqueued.id())
        .orElseThrow(() -> new IllegalStateException("El trabajo encolado no se encontró"));
    if (!owner.equals(job.owner())) {
      throw new IdempotencyKeyReusedException();
    }
    return job;
  }

  /** @param courseCohortId curso-cohorte dueño
   * @param kind tipo de trabajo
   * @param id identificador
   * @return el trabajo, si es de ese curso y tipo */
  public Optional<AuthoringJob> find(UUID courseCohortId, AuthoringJobKind kind, UUID id) {
    return store.find(courseCohortId, kind, id);
  }

  private String write(Object value) {
    try {
      return mapper.writeValueAsString(value);
    } catch (JsonProcessingException e) {
      throw new IllegalArgumentException("La entrada no se pudo serializar", e);
    }
  }

  static String sha256(String text) {
    try {
      var digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 no disponible", e);
    }
  }

  /** Pedido de un trabajo del asistente: curso, tipo, entrada, clave de idempotencia y dominio de IA al que se
   * atribuye la verificación del curso y el consumo.
   * @param courseCohortId curso-cohorte
   * @param kind tipo de trabajo
   * @param input entrada ya validada
   * @param idempotencyKey clave del pedido, o {@code null} para una nueva
   * @param domain dominio de IA de la verificación y del consumo */
  public record Submission(UUID courseCohortId, AuthoringJobKind kind, Object input, UUID idempotencyKey,
      AiCallDomain domain) {

    /** Pedido del asistente de rúbricas y golden set: atribuido al generador, como siempre.
     * @param courseCohortIdParam curso-cohorte
     * @param kindParam tipo de trabajo
     * @param inputParam entrada ya validada
     * @param idempotencyKeyParam clave del pedido, o {@code null} para una nueva */
    public Submission(UUID courseCohortIdParam, AuthoringJobKind kindParam, Object inputParam,
        UUID idempotencyKeyParam) {
      this(courseCohortIdParam, kindParam, inputParam, idempotencyKeyParam, AiCallDomain.GENERATOR);
    }

    /** Valida que el dominio esté informado. */
    public Submission {
      Objects.requireNonNull(domain, "domain es obligatorio");
    }
  }
}
