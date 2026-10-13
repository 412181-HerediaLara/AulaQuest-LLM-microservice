# Workflow diario de `llm-service`

Esta rutina aplica a los 12 integrantes (cinco parejas + referente de producto y facilitador). Las dos sincronizaciones semanales duran 45 minutos e incluyen la coordinación de dependencias; Planning, refinamientos, Review y Retro consumen la capacidad definida en el plan ([23 · §2](../07-planificacion-y-trabajo-equipo/03-plan-de-construccion-del-producto.md)

## Inicio

```bash
git fetch --all --prune
git status
git branch --show-current
```

En `develop`:

```bash
git checkout develop
git pull --ff-only origin develop
```

En una feature propia:

```bash
git fetch origin
git rebase origin/develop
```

No uses `git pull origin develop` dentro de una feature ni trabajes directamente en ramas protegidas.

## Tomar una tarea

1. Leer el sprint en el [backlog ejecutable](../07-planificacion-y-trabajo-equipo/04-backlog-ejecutable.md)
2. Comprobar requisitos previos, contrato, fuente normativa y dependencia externa.
3. Verificar DoR en el [playbook](../07-planificacion-y-trabajo-equipo/06-playbook-de-construccion.md)
4. Registrar responsable, horas, riesgo y dependencia en la plantilla del sprint.
5. Mover la tarea a `En progreso` y crear `feature/sNN/<id>-<slug>`.

## Implementar

- Seguir contrato → dominio/migración → aplicación → adaptadores → seguridad/resiliencia → observabilidad → pruebas → demo.
- Propagar `traceparent` y `X-Request-Id`; respetar `Idempotency-Key` y `eventId`.
- No guardar solución esperada en prompts, logs, respuestas ni fixtures.
- No inventar endpoints, eventos, campos, roles o datos de otro servicio.
- No editar migraciones aplicadas ni añadir fallback automático de modelo.
- Comunicar bloqueos el mismo día con dueño, contrato, fecha y alternativa.

```bash
git add -p
git commit -m "feat(tutor): aplicar guardia anti-fuga — LLM-S05"
git push -u origin feature/s05/llm-s05-tutor-anti-fuga
```

Usar Conventional Commits: `feat`, `fix`, `test`, `docs`, `refactor`, `chore`, `ci`.

## Ceremonias

| Ceremonia | Salida |
|---|---|
| Planning, 120 min | Objetivo, tareas, capacidad, gates y demo. |
| Sincronización ×2/semana, 45 min | Avance, próximo paso, bloqueo y coordinación de dependencias (compromisos con servicios consumidores). |
| Refinamiento ×2, 30 min | Historias futuras listas y dependencias. |
| Review/demo, 90 min | Incremento funcional y evidencia. |
| Retro, 60 min | Mejora accionable con dueño. |

## Incorporar el baseline de calidad en una rama previa a la migración

Checkstyle y PMD no se instalan globalmente en cada notebook. Maven los descarga mediante el
Wrapper **solo si** la rama contiene el baseline versionado: `.code_quality/` y los plugins del
`pom.xml` raíz. Por eso, una rama iniciada antes de la migración no puede demostrar cumplimiento
ejecutando únicamente `./mvnw verify`.

### 1. Publicar primero la migración de calidad

El responsable de la migración debe integrar su PR de baseline en `develop`. Ese cambio incluye
las reglas bajo `.code_quality/` y la configuración `maven-checkstyle-plugin` y
`maven-pmd-plugin` del `pom.xml` raíz. No copies los XML a una feature como solución temporal ni
instales plugins de IDE como sustituto: se perdería la fuente única de reglas.

Si todavía no llegó a `develop`, el equipo queda bloqueado para afirmar que las ramas antiguas
cumplen Checkstyle/PMD. Informá el bloqueo al responsable de la migración y esperá su integración.

### 2. Actualizar una feature ya existente

Con el baseline integrado en `develop`, cada integrante actualiza su rama antes de continuar:

```bash
git fetch origin
git switch develop
git pull --ff-only origin develop
git switch <tu-feature>
git rebase origin/develop
```

Resolvé cualquier conflicto con cuidado y no descartes cambios. Si el rebase modifica archivos,
las verificaciones previas dejan de valer y deben ejecutarse de nuevo.

### 3. Confirmar que el baseline está activo

Desde la raíz de la feature, comprobá los tres elementos antes de programar o publicar:

```bash
test -f .code_quality/checkstyle_rules.xml
test -f .code_quality/pmd_rules.xml
rg -n "maven-checkstyle-plugin|maven-pmd-plugin" pom.xml
```

Los tres comandos deben finalizar correctamente y el último debe mostrar ambos plugins. Después,
Maven Wrapper descarga las herramientas necesarias al ejecutar el gate; no requiere una
instalación manual de Checkstyle ni PMD en el sistema operativo.

Un plugin de IDE puede mostrar errores antes, pero es opcional y nunca reemplaza el comando Maven
ni las reglas versionadas. Si falta uno de los tres elementos, no hagas push: repetí el paso 2 o
reportá que `develop` aún no contiene la migración.

## Antes del push: gate local obligatorio

El push publica una rama para que otra persona la revise; no es una validación. Ejecutá este
procedimiento desde la raíz del repositorio cuando terminás un cambio y de nuevo si el rebase
modifica archivos de la feature. No hagas push si alguno de sus gates falla.

### 1. Actualizar y revisar la rama

```bash
git fetch origin
git rebase origin/develop
git status
git diff origin/develop...HEAD
git diff --check
```

Si el rebase tiene conflictos, resolvelos según la sección correspondiente de este documento y
repetí las verificaciones; un resultado previo ya no prueba la nueva combinación de cambios.

### 2. Ejecutar pruebas y quality gates

```bash
# Opcional pero recomendado: feedback rápido del componente modificado.
./mvnw test -Dtest=NombreDelTestTest

# Obligatorios para una rama backend que se va a publicar.
./mvnw clean compile
./mvnw verify
./mvnw jacoco:report
```

`verify` ejecuta la suite, Checkstyle, PMD, pruebas de integración y el gate de cobertura. No
modifiques `.code_quality/`, sus supresiones ni los umbrales para hacerlo pasar: corregí el código
o la prueba. Revisá el informe de cobertura generado en `app/target/site/jacoco/index.html` y
confirmá el mínimo vigente de 90%.

Si el cambio involucra un endpoint, evento, worker, contenedor o integración, agregá la prueba
funcional adecuada: caso exitoso y, como mínimo, un caso de validación y un fallo controlado de
servidor/red. Para cambios de `compose.yaml`, ejecutá también el smoke test indicado en
[`CONTRIBUTING.md`](../../CONTRIBUTING.md).

### 3. Revisar el paquete que vas a publicar

```bash
git status
git diff --cached
git log --oneline origin/develop..HEAD
```

Comprobá que no haya secretos, archivos generados, migraciones no autorizadas, cambios de contrato
sin aprobación ni modificaciones ajenas a la tarea. Hacé `git add -p`, creá commits pequeños y
convencionales, y dejá en la descripción del PR los comandos ejecutados y la evidencia funcional.

### Uso de agentes y skills

Si usás Codex u otro agente con skills, indicá la tarea y los límites del cambio. Cuando una skill
aplique, el agente debe leer primero su `SKILL.md` y seguir sus instrucciones; esto ayuda con
prácticas específicas, pero no reemplaza ninguno de los comandos anteriores. Pedile siempre que
informe: archivos modificados, tests/gates ejecutados, resultados y verificaciones no realizadas.

El agente no hace `git push`. La persona responsable revisa la evidencia, hace el push y abre el
PR hacia `develop`.

## Pre-PR

```bash
git diff origin/develop...HEAD
git diff --check
./mvnw verify
./mvnw jacoco:report
docker compose config
```

Comprobar contrato, migraciones desde base vacía, autorización, ownership, idempotencia, fallos, secretos y demo reproducible. El PR indica sprint/historia, resultado, contratos, migraciones, pruebas y comando de demo.

## Cierre

Actualizar tablero, horas y bloqueos; integrar features terminadas a `develop`; crear release solo si la demo y DoD pasan. El trabajo incompleto vuelve al backlog y se reestima.

## Anexo APB — explicaciones para quien recién empieza

Esta sección explica qué hace cada comando y qué decisión tomar. Si un comando devuelve un error, no lo repitas a ciegas: conserva la salida, informa el bloqueo y consulta al referente de la pareja.

| Comando | Qué hace | Cuándo usarlo |
|---|---|---|
| `git status` | Muestra archivos modificados, preparados y sin seguimiento. | Antes y después de cada tarea o cambio de rama. |
| `git fetch --all --prune` | Actualiza referencias remotas; no cambia tus archivos. | Al comenzar el día y antes de actualizar una feature. |
| `git pull --ff-only origin develop` | Actualiza `develop` sin crear merge automático. | Solo estando en `develop`. |
| `git rebase origin/develop` | Coloca tus commits encima del último `develop`. | En tu feature, antes de PR o cuando quedó atrasada. |
| `git diff origin/develop...HEAD` | Muestra exactamente lo que tu PR agrega. | Self-review antes de abrir PR. |
| `git diff --check` | Detecta espacios y errores de formato en el diff. | Siempre antes de PR. |
| `git add -p` | Permite elegir partes relacionadas para el próximo commit. | Para mantener commits pequeños. |
| `git log --oneline --decorate -10` | Resume los últimos commits y ramas. | Cuando no sabés dónde estás parado. |

### Crear una feature, explicado

La feature es una copia de trabajo aislada. Los cambios no afectan `develop` hasta que un PR sea revisado y mergeado:

`git checkout develop` cambia a la rama de integración; `git pull --ff-only origin develop` trae su versión actual; `git checkout -b feature/s05/llm-s05-tutor-anti-fuga` crea tu rama propia.

### Qué hacer ante conflictos de rebase

1. `git status` indica los archivos en conflicto.
2. Abrí cada archivo y conservá la combinación correcta, respetando contrato y cambios recientes.
3. Ejecutá las pruebas relevantes.
4. Marcá cada archivo resuelto con `git add <archivo>`.
5. Continuá con `git rebase --continue`.
6. Si no podés resolverlo con seguridad, usá `git rebase --abort`: vuelve al estado anterior del rebase y no borra tus commits.

### Conceptos mínimos

- **Working tree:** archivos que editaste pero todavía no están en un commit.
- **Commit:** cambio lógico guardado localmente.
- **Push:** publica tus commits en tu rama remota; no integra nada por sí solo.
- **Pull Request:** propuesta revisable para integrar una feature a `develop`.
- **Merge:** incorporación aprobada de una rama a otra.
- **Rebase:** actualización de la base de tu rama; no reemplaza la revisión.
- **DoR:** condiciones para poder comenzar una historia.
- **DoD:** condiciones para declarar terminada una historia.

Nunca uses `git reset --hard`, `git clean -fd` o `git push --force` para “arreglar” un problema sin autorización: pueden eliminar trabajo o evidencias.
