# Laboratorio y evidencia reproducible

El laboratorio separa los datos sintéticos de cualquier despliegue compartido.
Su objetivo es poder repetir una caída, un límite alcanzado o una carrera de
solicitudes conservando el mismo código y la misma configuración de partida.

## Identificar la versión

Desde la raíz del repositorio:

~~~bash
git status --short
git rev-parse HEAD
git rev-parse origin/develop
git merge-base HEAD origin/develop
git log -1 --format='%h %s'
git diff --check
~~~

Usar el commit completo en el registro de evidencia. Si hay cambios locales
sin commit, guardar su alcance y marcar la prueba como realizada sobre un árbol
de trabajo. Al publicar, confirmar que el commit publicado incluye ese árbol.

La base de comparación del recuento de líneas es el ancestro de la rama y
la base remota. Una integración de `develop` incorpora trabajo de otros PRs
que no debe atribuirse a esta corrección.

~~~bash
git diff --stat origin/develop...HEAD
git diff --numstat origin/develop...HEAD
git diff --name-only origin/develop...HEAD
~~~

El recuento se actualiza después de resolver el merge, agregar los archivos
nuevos y guardar los commits. Los archivos ignorados por Git, los informes
de cobertura y el HTML generado no forman parte de ese diff.

## Preparar herramientas

- Java 21 para compilar, ejecutar pruebas y generar Javadoc.
- El Maven Wrapper del repositorio o una versión de Maven equivalente.
- Docker en ejecución para PostgreSQL, Kafka y otros contenedores de prueba.
- Acceso a las dependencias Maven y a las imágenes definidas por las pruebas.
- Espacio para los volúmenes descartables y los informes de ejecución.
- Un entorno con la configuración de pruebas del repositorio.

En PowerShell comprobar la versión que realmente usará Maven:

~~~powershell
java -version
.mvnw.cmd --version
docker version
~~~

Si el equipo tiene más de un JDK, usar `JAVA_HOME` de la sesión y comprobarlo
en la salida de Maven. Evitar cambiar la configuración global solo para una
prueba. El JDK que usa el IDE puede ser distinto del que usa el wrapper.

Usar `-o` únicamente si todas las dependencias ya están disponibles en la
caché local. Un error de descarga no valida ni invalida un comportamiento
de LLM. Guardar el mensaje y resolver el requisito de infraestructura.

## Seleccionar dependencias de laboratorio

| Dependencia | Configuración mínima | Fallas que se pueden simular |
|---|---|---|
| Gateway | Identidades técnicas y humanas de prueba | Falta de scope, organización o autenticación |
| Cursos | Cohortes A y B con propiedad comprobada | IA deshabilitada, 404, 503, cambio de permiso |
| Identidad y Usuarios | Alumno, docente, admin y usuario ajeno | Permiso ausente o rol válido sin membresía |
| Backoffice | PAR-14 global y por organización | Configuración ausente, respuesta temporal o dato inválido |
| PostgreSQL | Base propia de LLM con Flyway | Lectura histórica, reserva concurrente y reinicio |
| Kafka | Tópicos de laboratorio y consumidor de resultados | Duplicados, salida de error, retraso de procesamiento |
| Proveedor simulado | Respuesta reproducible con tokens y latencia configurables | JSON inválido, timeout, HTTP 429 y HTTP 503 |

Para el primer pase de integración, usar los contenedores administrados por
Testcontainers. Las pruebas que comparten contexto reutilizan recursos en
la misma JVM. Arrancar servicios con Compose es útil para ejercicios manuales,
pero no reemplaza la configuración propia de la suite.

Para un ensayo manual, revisar primero el archivo Compose y los scripts del
repositorio. Usar un proyecto y volúmenes de laboratorio identificables.
Comprobar el destino antes de ejecutar un script que publique eventos,
reinicie servicios o escriba en una base.

### Identidades de prueba

Preparar dos organizaciones con al menos una cohorte cada una. Crear un
alumno A y un alumno B distintos, y un docente con membresía en una sola.
Las pruebas de acceso cruzado requieren un registro positivo que B pueda
consultar por derecho propio.

En MockMvc los filtros de prueba reciben cabeceras sintéticas para representar
el Gateway. En el laboratorio desplegado usar las credenciales de prueba
emitidas por la plataforma y entrar por el Gateway. No enviar cabeceras de
identidad inventadas a un servicio remoto.

No usar una clave de producción en un proveedor simulado. Para verificar
el encabezado de autenticación de un adaptador, una cadena sintética alcanza
y evita que el informe de WireMock guarde una credencial real.

### Separar perfiles de modelos

Un simulador de tutor debe poder:

1. Devolver texto válido con tokens conocidos.
2. Mantener una solicitud abierta mientras llega otra.
3. Fallar antes de emitir una respuesta.
4. Devolver una respuesta que el flujo considere inválida.
5. Contar las solicitudes por escenario y correlación.
6. Volver a responder normalmente tras el fallo.

El evaluador simulado debe devolver notas para las unidades activas de un
perfil de prueba. Mantener una respuesta válida y una por cada clase de error
que se quiere provocar. No usar notas de alumnos reales.

El moderador simulado debe distinguir texto sintético limpio, evidencia
marcada, JSON inválido y fallo técnico. Un caso con proveedor simulado no
certifica precisión, sesgo ni sensibilidad del modelo real.

## Ejecutar pruebas focalizadas

En PowerShell, desde la raíz:

~~~powershell
.mvnw.cmd -B test '-Dtest=GatewayTutorBudget*Test,TutorInputBoundaryRegressionTest' '-Dsurefire.failIfNoSpecifiedTests=false'
.mvnw.cmd -B test '-Dtest=CourseAiPermissionBoundaryTest,GatewayCourseAiEnabledClientTest' '-Dsurefire.failIfNoSpecifiedTests=false'
.mvnw.cmd -B test '-Dtest=CalibrationProviderEvidenceTest,RealCalibrationExecutorTest' '-Dsurefire.failIfNoSpecifiedTests=false'
.mvnw.cmd -B test '-Dtest=StructuredResponseAdversarialMatrixTest' '-Dsurefire.failIfNoSpecifiedTests=false'
.mvnw.cmd -B test '-Dtest=ModerationBoundaryRegressionTest,OpenAiModerationEvidenceRegressionTest' '-Dsurefire.failIfNoSpecifiedTests=false'
~~~

La opción de Surefire permite que módulos sin esas clases no fallen por
selección vacía. Comprobar en el resumen que la clase elegida efectivamente
corrió en el módulo `app`. Un `BUILD SUCCESS` sin casos ejecutados no es
evidencia del escenario.

Las clases terminadas en `IT` se ejecutan con Failsafe. El comando
`mvn test` no sustituye su ejecución. Para una revisión final usar la suite
completa; una selección de integraciones puede dejar la cobertura global
por debajo del umbral aun cuando el caso focalizado pase.

## Ejecutar la validación final

~~~powershell
git diff --check
.mvnw.cmd -B clean compile
.mvnw.cmd -B verify
.mvnw.cmd -B jacoco:report
.mvnw.cmd -B javadoc:javadoc
~~~

No ejecutar `clean` después de generar el reporte hasta haber guardado el
resultado. Los directorios `target` contienen archivos regenerables y
resultados de la ejecución, no cambios que deban entrar a la PR.

Si Javadoc no encuentra una clase de un módulo hermano, comparar la versión
local del artefacto con la rama probada. La compilación y la generación de
documentación usan fases distintas de Maven. Preparar el artefacto del
reactor con el mismo código y volver a correr el objetivo solicitado,
sin relajar la validación del Javadoc.

## Extraer resultados

| Control | Evidencia |
|---|---|
| Unitarias | Resumen de Surefire y archivos `target/surefire-reports` |
| Integración | Resumen de Failsafe y archivos `target/failsafe-reports` |
| Estilo | Resultado de Checkstyle por módulo |
| Análisis estático | Resultado de PMD por módulo y archivo si falla |
| Cobertura | Contadores de JaCoCo del módulo evaluado y umbrales activos |
| Javadoc | Resumen de Maven y existencia del índice HTML |
| Diff | Salida de `git diff --check` y estadística contra la base |
| Estado remoto | Commit de la rama publicada y commit que muestra la PR |

Registrar por separado los casos fallidos, los errores de ejecución y los
omitidos. No sumar los informes de una ejecución anterior a la actual.
Comprobar el nombre del módulo y la fecha de cada reporte si se ejecutaron
varios comandos en la misma sesión.

### Registro de una corrida

~~~text
Caso: TUT-QUOTA-02
Commit:
Base integrada:
Fecha UTC:
Entorno:
Actor y organización de prueba:
Configuración inicial:
Estímulo:
Resultado esperado:
Resultado observado:
Efecto en llamadas, reservas y registros:
Correlación:
Informe de prueba:
Estado: pendiente | aprobado | fallido | omitido | bloqueado
Limitaciones:
~~~

La plantilla es un ejemplo, no una afirmación de ejecución. Completar solo
campos observados. Para un rechazo, anotar el código y la correlación en
vez de copiar el cuerpo completo si contiene datos privados.

### Evidencia que se puede compartir

- Nombre de la clase y del caso de prueba.
- Commit del servicio, versión del esquema y perfil de laboratorio.
- Código HTTP y código público del problema.
- Estado de una reserva y delta de contadores.
- Identificadores sintéticos y marcas de tiempo UTC.
- Versión de la política sin tokens de acceso ni secretos.
- Extracto de un informe que no contiene prompts ni cuerpos de proveedor.

### Evidencia que debe quedarse fuera

- Claves del proveedor, cabeceras Authorization y tokens del Gateway.
- Soluciones esperadas, mensajes reales de alumnos y prompts completos.
- Dumps de bases, archivos de entorno y capturas con datos personales.
- Cuerpos de errores de proveedores que reflejan la petición.
- Listados de usuarios o credenciales de otras organizaciones.
- Informes generados dentro de `target` adjuntados al historial de Git.

## Repetir con un solo cambio por vez

Para un fallo de dependencia, conservar el mismo usuario, cohorte, política,
modelo y cuerpo. Cambiar solamente la respuesta del simulador. Usar una
nueva clave de operación si se necesita una invocación nueva.

Para idempotencia, conservar cuerpo y clave. Modificar el cuerpo solo en
el caso que espera un conflicto. Registrar cuándo se inició el primer
pedido y si ya había completado al llegar el segundo.

Para concurrencia, usar un mecanismo de coordinación en la prueba. Una
pausa arbitraria entre solicitudes no prueba que ambas hayan coincidido.
Hacer que el simulador confirme que la primera entró antes de liberar
la segunda.

Para expiración, usar un reloj controlado cuando el componente lo permite.
La comprobación exacta de medianoche UTC y de un TTL no debería esperar
a que cambie la hora real del equipo.

## Cerrar el laboratorio

1. Guardar las evidencias autorizadas.
2. Confirmar que las pruebas no dejaron procesos propios activos.
3. Identificar los recursos descartables por el proyecto de laboratorio.
4. Retirar únicamente esos recursos con el mecanismo del entorno.
5. Verificar que no haya cambios versionados generados por la ejecución.
6. Registrar qué casos manuales siguen pendientes.
7. Confirmar el commit de la rama y su estado de integración con la base.

Si falla una dependencia compartida, detener los experimentos de carga y
guardar la evidencia del caso mínimo. El objetivo del ensayo es reproducir
una diferencia, no ampliar el impacto de la falla.
