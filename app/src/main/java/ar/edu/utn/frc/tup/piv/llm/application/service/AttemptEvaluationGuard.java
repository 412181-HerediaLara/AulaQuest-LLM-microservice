package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import java.sql.Savepoint;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Aísla un error inesperado al evaluar: corre el trabajo detrás de un
 * savepoint JDBC (el administrador de transacciones es el de JPA y no soporta
 * NESTED), deshace lo que quedó a medias y deja el intento en la cola de
 * reintentos. Si ni eso se puede, la excepción sube y el bus reentrega. */
@Component
public class AttemptEvaluationGuard {
  /** Registrador de los errores inesperados. */
  private static final Logger LOG = LoggerFactory.getLogger(AttemptEvaluationGuard.class);

  /** Evaluador, que sabe cómo dejar un intento en la cola de reintentos. */
  private final AttemptEvaluationService evaluation;
  /** Da la conexión que comparte la transacción del consumidor. */
  private final JdbcTemplate jdbc;

  /** @param evaluationParam evaluador de intentos
   * @param jdbcParam acceso JDBC que comparte la transacción */
  public AttemptEvaluationGuard(AttemptEvaluationService evaluationParam, JdbcTemplate jdbcParam) {
    this.evaluation = evaluationParam;
    this.jdbc = jdbcParam;
  }

  /** Ejecuta el trabajo detrás de un savepoint. Ante una excepción deshace lo
   * que el trabajo hizo y encola el intento para reintentarlo.
   * @param attempt intento que se está evaluando
   * @param work evaluación del intento */
  public void run(ClosedAttempt attempt, Runnable work) {
    jdbc.execute(
        (ConnectionCallback<Void>)
            connection -> {
              Savepoint savepoint = connection.setSavepoint();
              try {
                work.run();
                connection.releaseSavepoint(savepoint);
              } catch (RuntimeException unexpected) {
                connection.rollback(savepoint);
                LOG.error(
                    "Excepción inesperada al evaluar, el intento queda en la cola de"
                        + " reintentos [attemptId={}]",
                    attempt.attemptId(),
                    unexpected);
                evaluation.deferAfterUnexpectedFailure(attempt);
              }
              return null;
            });
  }
}
