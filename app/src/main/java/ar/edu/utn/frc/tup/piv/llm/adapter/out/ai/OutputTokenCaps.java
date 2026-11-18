package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

// Output-token cap of each model function, as configured. `//` and not
// Javadoc: Checkstyle asks for one @param per component.
//  - evaluator: EVALUATOR cap.
//  - generator: GENERATOR cap.
//  - authoring: AUTHORING cap.
//  - agent: AGENT cap.
//  - practical: PRACTICAL_GRADER cap.
public record OutputTokenCaps(int evaluator, int generator, int authoring, int agent, int practical) {
}
