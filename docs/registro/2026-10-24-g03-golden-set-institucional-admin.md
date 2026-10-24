# El admin arma el golden set institucional, y una corrida aprobada que no pudo promover deja rastro

Fecha: 2026-10-24. Épica «#345 · G03 Evaluador». Responsable: Constantino Picco.
Rama: `feature/golden-set-institucional-admin` (desde `develop` 1f86f9165).

## Decisión anterior

- El perfil institucional (`POST /admin/institutional-calibration/profile`) exige un golden set publicado de
  alcance `PLATFORM`, pero ninguna ruta lo creaba. El único escritor era el seed de demo
  (`InstitutionalCalibrationDemoSeed`, perfiles `dev`/`test`); el golden set institucional del servidor se cargó
  a mano en la base ([g03-evaluador-modelo-calibrado](2026-10-18-g03-evaluador-modelo-calibrado.md)).
- Una corrida institucional `PASSED` llamaba a `CalibratedEvaluatorPromotion.promote`: verificar el chat y
  activar el deployment en una transacción, y después asignarle `EVALUATOR`. Si la activación fallaba, la
  excepción llegaba a `RealCalibrationExecutor.handleFailure` con la corrida ya cerrada, que solo la logueaba.
- `POST /admin/evaluator-models/{id}/select-for-calibration` aceptaba cualquier deployment no deshabilitado,
  aunque `activate()` exige un candidato con tarjeta (`candidate_slot`) y sin archivar.

## Motivo

- El admin no podía armar ni versionar el golden set institucional desde la API ni desde el front: la pantalla
  del Backoffice (`/admin/llm/golden-set/cases`) era un placeholder porque no había endpoint.
- En el servidor, las corridas institucionales del 23/10 a las 17:14 y 20:11 UTC quedaron `PASSED` con sus
  deployments en `CANDIDATE`, sin `chat_verified_at` ni auditoría de promoción: los dos se habían elegido para
  calibrar sin tarjeta, la activación falló, la transacción deshizo la verificación y el único rastro fue un
  `ERROR` que el redeploy de esa noche borró. El evaluador siguió siendo el de la corrida de las 10:43.

## Regla vigente

1. **Golden set institucional por API** (`AdminGoldenSetController`, `/admin/golden-sets`, solo ADMIN o el
   gestor institucional): listar, crear un borrador, ver una versión con sus casos, agregar, editar y quitar
   casos de un borrador, publicar, crear la versión siguiente (copia los casos) y borrar un borrador que
   ninguna corrida usó. Misma tabla y mismo ciclo que el golden set de curso (`PlatformGoldenSetRepository`
   reutiliza los lectores de casos de `CourseGoldenSetRepository`), con las mismas reglas: 3 a 5 casos para
   publicar, puntajes enteros de 0 a 100, transcripción anonimizada, autor = quien carga. El nombre es único
   entre los institucionales vigentes, sin distinguir mayúsculas (409 `LLM_GOLDEN_SET_ALREADY_EXISTS`; no hay
   índice único para `PLATFORM`, así que un lock de transacción serializa las altas) y de hasta 160 caracteres
   (422). Tocar los casos de una versión que no existe es 404, no 409.
2. **Los puntajes son las cinco dimensiones institucionales** (`AUTONOMY`, `CLARITY`, `PROGRESSION`,
   `COMPLIANCE`, `EFFICIENCY`), ni una más ni una menos: la rúbrica de plataforma es fija.
3. **Publicar vence las corridas institucionales de la familia** (`CalibrationExpirationService.expireByGoldenSet`,
   que ya cubría la etapa `PLATFORM`): hay que volver a calibrar con la versión nueva. Los cursos ven la
   versión publicada en `GET /courses/{courseId}/golden-sets/base-versions` y la copian como siempre.
4. **Una activación fallida queda auditada** (`EVALUATOR_PROMOTION_FAILED` con el código del catálogo, métrica
   `llm.evaluator.promotion.failures` y log con deployment y corrida), igual que una asignación fallida. La
   corrida sigue `PASSED` y el evaluador no cambia; ya no se propaga la excepción. Con la reasignación apagada
   (`llm.calibrations.promote-evaluator.enabled=false`), una activación exitosa audita `EVALUATOR_ACTIVATED`.
5. **`GET /admin/institutional-calibration/runs/{runId}` suma `evaluator_promotion`**: `PROMOTED`, `ACTIVATED`
   (activo sin reasignar EVALUATOR), `FAILED` (con `reason_code` y `at`) o `NONE` si la corrida aprobó sin dejar
   rastro (anterior a este registro). Se conserva si la corrida aprobada después venció; null si no aprobó ni
   dejó rastro. Sale del último evento de auditoría de la corrida (`CalibrationAuditPort.lastEvaluatorPromotion`).
6. **Elegir para calibrar exige un candidato activable**: con tarjeta y sin archivar. Si no, 409
   `LLM_CANDIDATE_NOT_FOUND` con el motivo. Así una corrida aprobada siempre puede promover su modelo. La
   selección es una sola transacción: si el candidato nuevo se rechaza, el que estaba elegido sigue elegido.

Sin migración: las tablas `golden_set_families` (scope `PLATFORM`, `course_id` nulo), `golden_set_versions` y
`golden_set_cases` ya existían. OpenAPI 4.20.0 (aditivo): las nueve rutas, el parámetro
`InstitutionalGoldenSetVersionId`, el esquema `EvaluatorPromotion` y `InstitutionalRunDetail.evaluator_promotion`.
Sin cambios en AsyncAPI ni dependencias nuevas.

## Qué queda igual

- La rúbrica con la que se corrige a los alumnos sigue saliendo de `llm.evaluation.rubric-version-id`, no del
  perfil institucional. Si se quiere que la nota use la rúbrica del perfil, es una decisión aparte.
- El seed de demo y la carga por curso no cambian. El golden set institucional del servidor (familia
  «Golden Set institucional (5 rúbricas fijas)») ya es de alcance plataforma y aparece en el listado nuevo.

## Pendiente

- Front del Backoffice: perfil editable, la pantalla del golden set institucional en lugar del placeholder, y
  en las corridas elegir el candidato, probar el chat y mostrar `evaluator_promotion`.

## Evidencia

- Unitarios: `PlatformGoldenSetServiceTest` (reglas de puntajes, tamaño, publicación, versión siguiente, borrado),
  `CalibratedEvaluatorPromotionTest` (una activación fallida audita, mide y no asigna; con el interruptor apagado
  audita `EVALUATOR_ACTIVATED`), `ProviderCredentialRepositoryTest`, `InstitutionalCalibrationControllerTest`
  (claves de `evaluator_promotion`) y `AdminControllersCoverageTest` (`ACTIVATED`, rastro de una corrida vencida,
  `NONE` y null).
- IT con Postgres: `AdminGoldenSetControllerIT` (crear, 409 al publicar con dos casos y 400 con puntajes incompletos, publicar,
  409 al tocar una publicada, el perfil institucional la acepta, la versión siguiente copia los casos, un curso
  la ve como base, 403 para un docente, nombre repetido 409 y largo 422, 404 al tocar casos de una versión
  inexistente, orden del caso nuevo después de quitar uno del medio), más `PlatformCalibrationIT` (elegir un
  candidato sin tarjeta deja elegido al anterior), `GoldenSetFlowIT`, `CredentialFlowIT` y
  `AllEndpointsRequireIdentityIT` (inventario 319 → 328).
- Gate de `AGENTS.md` §6.D: ver el PR.
