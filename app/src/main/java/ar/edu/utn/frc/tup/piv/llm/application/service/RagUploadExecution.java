package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.function.Supplier;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Fases locales de la subida y codec de su replay durable. */
final class RagUploadExecution {
  /** Sin transacción solo en fixtures explícitos; producción usa el manager real. */
  private final TransactionOperations transactions;
  /** JSON canónico del replay. */
  private final ObjectMapper mapper;

  /** @param manager datasource propio o null en fixtures
   * @param mapperParam JSON */
  RagUploadExecution(PlatformTransactionManager manager, ObjectMapper mapperParam) {
    transactions = manager == null ? TransactionOperations.withoutTransaction() : new TransactionTemplate(manager);
    mapper = mapperParam;
  }

  /** Impide sostener locks del consumidor durante extracción o IA. */
  void requireOutside() {
    if (TransactionSynchronizationManager.isActualTransactionActive()) {
      throw new IllegalStateException("La ingesta no puede invocar IA dentro de una transacción exterior");
    }
  }

  /** @param <T> resultado
   * @param work fase exclusivamente local
   * @return resultado confirmado */
  <T> T local(Supplier<T> work) {
    return transactions.execute(status -> work.get());
  }

  /** Libera la reserva de un pedido rechazado. Si la base tampoco permite
   * liberarla, la falla original sigue siendo la que ve el llamador.
   * @param release borrado de la reserva sin respuesta
   * @param failure falla que interrumpió el pedido */
  void releaseQuietly(Runnable release, Exception failure) {
    try {
      local(() -> {
        release.run();
        return null;
      });
    } catch (RuntimeException releaseFailure) {
      failure.addSuppressed(releaseFailure);
    }
  }

  /** @param node resultado durable
   * @return documento original */
  RagDocument parse(JsonNode node) {
    try {
      return mapper.treeToValue(node, RagDocument.class);
    } catch (com.fasterxml.jackson.core.JsonProcessingException failure) {
      throw new IllegalStateException("No se pudo leer la respuesta idempotente de la fuente", failure);
    }
  }
}
