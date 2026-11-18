package ar.edu.utn.frc.tup.piv.llm.application.inference;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceOperationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceCorrelation;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceTimeline;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/** Repositorio, presupuesto y modelo falsos para el núcleo de inferencia. */
final class InferenceTestDoubles {
  static final String SCHEMA = "{\"type\":\"object\",\"required\":[\"score\"],\"additionalProperties\":false,"
      + "\"properties\":{\"score\":{\"type\":\"integer\",\"minimum\":0,\"maximum\":100}}}";
  static final InferenceKey KEY = new InferenceKey("practical-challenge-service", UUID.randomUUID(), UUID.randomUUID());
  static final InferenceOperation.Payload PAYLOAD =
      new InferenceOperation.Payload("Corregí con la rúbrica", "código", SCHEMA, new BigDecimal("0.02"));

  private InferenceTestDoubles() {
  }

  /** Repositorio en memoria con compare-and-set por estado. */
  static class Operations implements InferenceOperationRepository {
    final Map<InferenceKey, InferenceOperation> rows = new ConcurrentHashMap<>();
    /** Si se fija, el próximo replace pierde contra otro intento. */
    InferenceOperation interloper;
    /** Operaciones despertadas por un reintento del llamador. */
    final List<InferenceKey> woken = new ArrayList<>();
    /** Aceptación que informa la línea de tiempo. */
    Instant createdAt = Instant.now();
    /** Primer despacho, como en el repositorio persistente. */
    Instant dispatchedAt;
    /** Primera espera al proveedor, como la columna provider_wait_started_at. */
    Instant providerWaitStartedAt;
    /** Reloj con el que se anota esa espera. */
    java.util.function.Supplier<Instant> waitClock = Instant::now;

    @Override
    public void markProviderWait(InferenceKey key) {
      if (providerWaitStartedAt == null) {
        providerWaitStartedAt = waitClock.get();
      }
    }

    @Override
    public Optional<Instant> providerWaitStartedAt(InferenceKey key) {
      return Optional.ofNullable(providerWaitStartedAt);
    }

    @Override
    public Optional<InferenceOperation> find(InferenceKey key) {
      return Optional.ofNullable(rows.get(key));
    }

    @Override
    public boolean insert(InferenceOperation operation) {
      return rows.putIfAbsent(operation.key(), operation) == null;
    }

    @Override
    public boolean replace(InferenceOperation current, InferenceOperation next) {
      if (interloper != null) {
        rows.put(current.key(), interloper);
        interloper = null;
        return false;
      }
      var stored = rows.get(current.key());
      if (stored == null || stored.status() != current.status()) {
        return false;
      }
      if (next.status() == InferenceStatus.DISPATCHED && dispatchedAt == null) {
        dispatchedAt = createdAt;
      }
      rows.put(current.key(), next);
      return true;
    }

    @Override
    public List<InferenceKey> claimRunnable(int limit, Duration backoff) {
      return keysIn(limit, InferenceStatus.ACCEPTED, InferenceStatus.WAITING);
    }

    @Override
    public List<InferenceKey> claimUnresolved(int limit, Duration backoff) {
      return keysIn(limit, InferenceStatus.OUTCOME_UNKNOWN, InferenceStatus.DISPATCHED);
    }

    @Override
    public List<InferenceKey> claimExpiredHolds(int limit, Duration backoff) {
      return rows.values().stream().filter(op -> op.status() == InferenceStatus.WAITING
          && op.detail().aiHoldUntil() != null).map(InferenceOperation::key).limit(limit).toList();
    }

    @Override
    public Optional<InferenceTimeline> timeline(InferenceKey key) {
      return find(key).map(op -> new InferenceTimeline(createdAt, dispatchedAt, null, null));
    }

    @Override
    public Optional<InferenceCorrelation> correlation(InferenceKey key) {
      return find(key).map(op -> new InferenceCorrelation("request-1", "00-trace-span-01"));
    }

    @Override
    public void wake(InferenceKey key) {
      woken.add(key);
    }

    @Override
    public int purge(Instant now) {
      return 0;
    }

    private List<InferenceKey> keysIn(int limit, InferenceStatus... statuses) {
      var wanted = List.of(statuses);
      return rows.values().stream().filter(op -> wanted.contains(op.status()))
          .map(InferenceOperation::key).limit(limit).toList();
    }
  }

  /** Bolsa con saldo configurable que registra lo que pasa. */
  static final class Budget implements InferenceBudgetPort {
    boolean available = true;
    final Map<InferenceKey, BigDecimal> held = new HashMap<>();
    final List<String> events = new ArrayList<>();
    /** Gasto anotado sin reserva, como el de una organización que corrigió por la key del docente. */
    final Map<InferenceKey, BigDecimal> recorded = new HashMap<>();
    /** Si se fija, anotar el gasto falla. */
    boolean recordFails;

    @Override
    public boolean reserve(InferenceKey key, BigDecimal estimatedUsd) {
      if (held.containsKey(key)) {
        return true;
      }
      if (!available) {
        return false;
      }
      held.put(key, estimatedUsd);
      events.add("reserve");
      return true;
    }

    @Override
    public void release(InferenceKey key) {
      held.remove(key);
      events.add("release");
    }

    @Override
    public void settle(InferenceKey key, BigDecimal actualUsd) {
      held.remove(key);
      events.add("settle " + actualUsd);
    }

    @Override
    public void record(InferenceKey key, BigDecimal actualUsd) {
      if (recordFails) {
        throw new IllegalStateException("record failed");
      }
      recorded.put(key, actualUsd);
      events.add("record " + actualUsd);
    }
  }

  /** Modelo con respuesta programable que cuenta los envíos. */
  static final class Model implements InferenceModelPort {
    boolean available = true;
    boolean ready = true;
    /** Por dónde sale la función según la política. */
    Route route = Route.ORGANIZATION;
    BigDecimal estimate = BigDecimal.ZERO;
    Supplier<Reply> next = () -> reply("{\"score\":80}");
    Optional<Reply> recorded = Optional.empty();
    int invocations;

    static Reply reply(String text) {
      return new Reply(text, false, new BigDecimal("0.015"), true);
    }

    @Override
    public Reply invoke(InferenceKey key, InferenceOperation.Payload payload) {
      invocations++;
      return next.get();
    }

    @Override
    public boolean available(UUID courseCohortId) {
      return available;
    }

    @Override
    public boolean ready(UUID courseCohortId) {
      return ready;
    }

    @Override
    public Route route(UUID courseCohortId) {
      return route;
    }

    @Override
    public BigDecimal estimateUsd(UUID courseCohortId, List<InferenceOperation.Message> messages,
        Integer maxOutputTokens) {
      return estimate;
    }

    @Override
    public Optional<Reply> lookup(InferenceKey key) {
      return recorded;
    }
  }
}
