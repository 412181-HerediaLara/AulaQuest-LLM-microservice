package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.AssignmentWarning;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationTeamReadPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationTeamReadPort.Member;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;

/** Lectura del equipo de evaluación y calibración de la organización: el
 * evaluador principal, el segundo evaluador, el árbitro y el copiloto, con su
 * credencial, su modelo, si tienen límites cargados y la advertencia de
 * familia. Solo lee: asignar sigue siendo {@link ModelAssignmentService}. */
@Service
public class EvaluationTeamReadService {
  /** Funciones del equipo, en el orden en que se muestran. */
  public static final List<ModelFunction> TEAM = List.of(ModelFunction.EVALUATOR, ModelFunction.EVALUATOR_B,
      ModelFunction.EVALUATOR_ARBITER, ModelFunction.CALIBRATION_COPILOT);

  /** Lectura de las asignaciones. */
  private final EvaluationTeamReadPort team;

  /** @param teamParam lectura de las asignaciones del equipo */
  public EvaluationTeamReadService(EvaluationTeamReadPort teamParam) {
    this.team = teamParam;
  }

  /** Equipo leído de la organización.
   * @param members una entrada por función del equipo, en orden; las sin
   *     modelo traen {@code assigned == null}
   * @param warning advertencia de misma familia entre el principal y el segundo
   *     evaluador, o nulo */
  public record TeamView(List<Slot> members, AssignmentWarning warning) { }

  /** Una función del equipo.
   * @param function función
   * @param assigned modelo asignado, o nulo si no tiene */
  public record Slot(ModelFunction function, Member assigned) { }

  /** @return el equipo de la organización de la llamada */
  public TeamView read() {
    List<Member> found = team.read(TEAM);
    List<Slot> slots = TEAM.stream()
        .map(function -> new Slot(function, found.stream()
            .filter(member -> member.function() == function).findFirst().orElse(null)))
        .toList();
    return new TeamView(slots, family(slots).orElse(null));
  }

  private static Optional<AssignmentWarning> family(List<Slot> slots) {
    Member principal = of(slots, ModelFunction.EVALUATOR);
    Member second = of(slots, ModelFunction.EVALUATOR_B);
    if (principal == null || second == null) {
      return Optional.empty();
    }
    return EvaluationTeamChangeNotifier.familyWarning(principal.modelId(), second.modelId());
  }

  private static Member of(List<Slot> slots, ModelFunction function) {
    return slots.stream().filter(slot -> slot.function() == function).findFirst().map(Slot::assigned)
        .orElse(null);
  }
}
