package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import ar.edu.utn.frc.tup.piv.llm.application.model.StudentUsage;
import ar.edu.utn.frc.tup.piv.llm.application.model.StudentUsagePage;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseStudentUsageQuery;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Uso del tutor por alumno de una cohorte: solo UUID, sin nombres.
 * @param courseCohortId cohorte consultada
 * @param scope período y modo con que se consultó
 * @param paging posición de la página
 * @param items alumnos, del último uso al más antiguo
 * @param generatedAt cuándo se armó, ISO-8601 UTC */
public record CourseStudentUsageResponse(
    @JsonProperty("course_cohort_id") UUID courseCohortId,
    @JsonUnwrapped Scope scope,
    @JsonUnwrapped Paging paging,
    List<Item> items,
    @JsonProperty("generated_at") String generatedAt) {

  /** @param query consulta ya validada
   * @param result página de alumnos
   * @param now instante en que se arma la respuesta
   * @return la respuesta de cable */
  public static CourseStudentUsageResponse of(CourseStudentUsageQuery query, StudentUsagePage result, Instant now) {
    return new CourseStudentUsageResponse(query.courseCohortId(),
        new Scope(ConsumptionPeriodResponse.of(query.filter()), query.filter().includeNonAi()),
        new Paging(query.page(), query.size(), result.hasMore(), result.totalItems()),
        result.items().stream().map(Item::from).toList(), now.toString());
  }

  /** Con qué se consultó.
   * @param period período UTC
   * @param includeNonAi si cuenta el consumo cuando el curso no usa IA */
  public record Scope(ConsumptionPeriodResponse period, @JsonProperty("include_non_ai") boolean includeNonAi) { }

  /** Posición de la página y total de alumnos del período.
   * @param page desde cero
   * @param size filas pedidas
   * @param hasMore si hay una página siguiente
   * @param totalItems alumnos con uso en todo el período */
  public record Paging(int page, int size, @JsonProperty("has_more") boolean hasMore,
      @JsonProperty("total_items") long totalItems) { }

  /** @param studentId alumno
   * @param calls llamadas al tutor
   * @param tokensIn tokens de entrada
   * @param tokensOut tokens de salida
   * @param lastUsedAt última llamada del período, ISO-8601 UTC */
  public record Item(
      @JsonProperty("student_id") UUID studentId,
      long calls,
      @JsonProperty("tokens_in") long tokensIn,
      @JsonProperty("tokens_out") long tokensOut,
      @JsonProperty("last_used_at") String lastUsedAt) {

    static Item from(StudentUsage usage) {
      return new Item(usage.studentId(), usage.calls(), usage.tokensIn(), usage.tokensOut(),
          usage.lastUsedAt().toString());
    }
  }
}
