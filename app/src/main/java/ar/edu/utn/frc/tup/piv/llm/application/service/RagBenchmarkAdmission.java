package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagBenchmarkPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagBenchmarkRun;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagModality;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Reserva la identidad del benchmark antes de invocar embeddings. */
@Component
public final class RagBenchmarkAdmission {
  /** Namespace separado de comandos económicos y subidas. */
  private static final String OPERATION = "rag.benchmark.run";
  /** Estado histórico de reutilizar una clave con otro pedido. */
  private static final int HTTP_UNPROCESSABLE = 422;
  /** Registro durable de idempotencia. */
  private final VerificationIdempotencyPort idempotency;
  /** Corridas históricas y nuevas. */
  private final RagBenchmarkPort runs;
  /** JSON de replay y huella. */
  private final ObjectMapper mapper;
  /** Claim y resultado se escriben en fases cortas, nunca alrededor de IA. */
  private final TransactionTemplate transactions;

  /** @param idempotencyParam registro existente
   * @param runsParam corridas
   * @param mapperParam JSON
   * @param manager transacciones cortas */
  public RagBenchmarkAdmission(VerificationIdempotencyPort idempotencyParam, RagBenchmarkPort runsParam,
      ObjectMapper mapperParam, PlatformTransactionManager manager) {
    idempotency = idempotencyParam;
    runs = runsParam;
    mapper = mapperParam;
    transactions = new TransactionTemplate(manager);
  }

  /** @param request parámetros completos del pedido
   * @param actor administrador ya autorizado
   * @param key clave externa opcional
   * @param computation cálculo sin transacción
   * @return resultado durable o replay, sin repetir embeddings */
  public RagBenchmarkRun run(Request request, CallerIdentity actor, String key, Supplier<RagBenchmarkRun> computation) {
    if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
      throw new IllegalStateException("El benchmark no puede invocar IA dentro de una transacción exterior");
    }
    String normalized = RagBenchmarkIdempotency.normalize(key);
    if (normalized == null) {
      RagBenchmarkRun result = computation.get();
      transactions.executeWithoutResult(status -> runs.saveRun(result, null));
      return result;
    }
    UUID identity = UUID.nameUUIDFromBytes(normalized.getBytes(StandardCharsets.UTF_8));
    String storedKey = "admitted:" + UUID.nameUUIDFromBytes(
        (actor.serviceId() + ":" + actor.delegatedUserId() + ":" + identity).getBytes(StandardCharsets.UTF_8));
    String hash = fingerprint(request);
    var replay = transactions.execute(status -> idempotency.replay(OPERATION, actor, identity, hash));
    if (replay != null && replay.isPresent()) {
      return mapper.convertValue(replay.get(), RagBenchmarkRun.class);
    }
    // La reserva ya confirmó. Un rechazo previo a vectorizar (curso sin IA,
    // sin casos o sin documentos, clave de otra corrida) la libera: si no, la
    // clave respondería "en curso" para siempre. Una falla incierta, posterior
    // a invocar embeddings, conserva la reserva para no pagar dos veces.
    try {
      return admitted(request, actor, normalized, identity, storedKey, computation);
    } catch (RuntimeException failure) {
      if (rejectedBeforeDispatch(failure)) {
        try {
          transactions.executeWithoutResult(status -> idempotency.release(OPERATION, actor, identity));
        } catch (RuntimeException releaseFailure) {
          failure.addSuppressed(releaseFailure);
        }
      }
      throw failure;
    }
  }

  private static boolean rejectedBeforeDispatch(RuntimeException failure) {
    return failure instanceof CourseAiDisabledException
        || failure instanceof RagBenchmarkService.NoBenchmarkCasesException
        || failure instanceof RagBenchmarkService.NoActiveDocumentsException
        || failure instanceof CodedException coded
            && CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED.equals(coded.code());
  }

  private RagBenchmarkRun admitted(Request request, CallerIdentity actor, String normalized, UUID identity,
      String storedKey, Supplier<RagBenchmarkRun> computation) {
    var legacy = runs.findRunByIdempotencyKey(normalized);
    if (legacy.isPresent()) {
      var result = legacy.get();
      if (!result.courseCohortId().equals(request.courseCohortId())
          || request.policy() != null || request.modality() != RagModality.CON_IA) {
        throw new CodedException(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED,
            "La corrida existente no acredita los parámetros solicitados").withHttpStatus(HTTP_UNPROCESSABLE);
      }
      transactions.executeWithoutResult(status ->
          idempotency.complete(OPERATION, actor, identity, result.id(), mapper.valueToTree(result)));
      return result;
    }
    RagBenchmarkRun result = computation.get();
    transactions.executeWithoutResult(status -> {
      runs.saveRun(result, storedKey);
      idempotency.complete(OPERATION, actor, identity, result.id(), mapper.valueToTree(result));
    });
    return result;
  }

  private String fingerprint(Request request) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsBytes(request)));
    } catch (NoSuchAlgorithmException | JsonProcessingException failure) {
      throw new IllegalStateException("No se pudo identificar la corrida del benchmark", failure);
    }
  }

  /** @param courseCohortId cohorte medida
   * @param policy política explícita o null para usar la vigente
   * @param modality modalidad de recuperación */
  public record Request(UUID courseCohortId, SupportPolicy policy, RagModality modality) { }
}
