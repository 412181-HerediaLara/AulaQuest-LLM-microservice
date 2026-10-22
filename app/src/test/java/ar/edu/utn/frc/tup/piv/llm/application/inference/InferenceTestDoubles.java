package ar.edu.utn.frc.tup.piv.llm.application.inference;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceOperationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation;
import java.math.BigDecimal;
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
      rows.put(current.key(), next);
      return true;
    }
  }

  /** Bolsa con saldo configurable que registra lo que pasa. */
  static final class Budget implements InferenceBudgetPort {
    boolean available = true;
    final Map<InferenceKey, BigDecimal> held = new HashMap<>();
    final List<String> events = new ArrayList<>();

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
  }

  /** Modelo con respuesta programable que cuenta los envíos. */
  static final class Model implements InferenceModelPort {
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
    public Optional<Reply> lookup(InferenceKey key) {
      return recorded;
    }
  }
}
