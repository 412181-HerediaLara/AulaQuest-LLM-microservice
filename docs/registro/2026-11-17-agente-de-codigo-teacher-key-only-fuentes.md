# Agente de código en TEACHER_KEY_ONLY: key del alumno, del docente y organización

Fecha: 2026-11-17. Cambio de comportamiento sin cambio de esquema (`llm-service.openapi.yaml` 4.103.0). Sin migración.

- **Brecha.** Con `code_agent` en `TEACHER_KEY_ONLY`, la admisión de `POST /assistant/steps` preguntaba a la compuerta con la key de la plataforma y la compuerta rechazaba toda fuente en el asistente, así que ningún turno de Asistido o Agente respondía, ni con la key del docente que habilitó la 4.96.0 ni con la del alumno.
- **Decisión.** La compuerta admite la key del alumno y la del docente para `code_agent` en el asistente con `TEACHER_KEY_ONLY`; la de la plataforma sigue rechazada ahí y la organización entra solo por el respaldo. La admisión vuelve a evaluar ese rechazo como docente. Orden del turno: alumno (si la política del curso la admite), docente, organización con respaldo. `STUDENT_ONLY` sin key del alumno que sirva: 424, sin pasar al docente. Sin reintento del mismo paso con otra key.
- **Lo que no cambia.** `ORGANIZATION`, `OFF`, el moderador y el tutor socrático en `TEACHER_KEY_ONLY`.
- **Documentos.** ADR-032 (tabla de usos y decisiones por delegación), `docs/contracts/assistant-steps.md`, OpenAPI 4.103.0.
- **Pruebas.** `FunctionGateServiceTest`, `AssistantStepServiceTest`, `CourseStudentKeyPolicyServiceModeTest`, `CodeAgentTeacherKeyOnlySourcesIT` (casos alumno, docente, docente en nivel AGENT, key del alumno fallando, docente rechazado con respaldo, respaldo sin keys, sin keys ni respaldo, STUDENT_ONLY y niveles) y `OpenApiContractTest`.
