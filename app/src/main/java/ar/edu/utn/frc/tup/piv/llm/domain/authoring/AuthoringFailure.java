package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

/** Safe request failure: stable code and detail without secrets or prompts.
 * @param code stable client-facing code
 * @param detailSafe teacher-safe detail */
public record AuthoringFailure(String code, String detailSafe) { }
