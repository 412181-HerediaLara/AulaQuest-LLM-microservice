# Instrucciones inviolables de calidad

- Checkstyle y PMD son obligatorios: no modificar reglas, configuración, exclusiones ni
  supresiones para hacer pasar el análisis.
- La cobertura mínima es 90%: no bajar umbrales, excluir código o eliminar/comentar tests
  fallidos para obtener un gate verde.
- El código y las pruebas se adaptan a las reglas vigentes. Si dos reglas parecen entrar en
  conflicto, resolverlo mediante diseño y código compatible, nunca debilitando el gate.
- No alterar contratos HTTP/AsyncAPI, migraciones, dependencias, CI o configuración de
  infraestructura sin autorización explícita del usuario.
- Antes de declarar finalizado un cambio, ejecutar las verificaciones pertinentes con Java 21,
  incluyendo Checkstyle, PMD, tests y cobertura según corresponda.

## Gate obligatorio antes de declarar listo un cambio

Antes de afirmar que un cambio está listo, de recomendar que una persona haga `git push` o de
abrir/preparar un PR, el agente **debe** ejecutar desde la raíz del repositorio y reportar el
resultado de los controles que apliquen:

```bash
git diff --check
./mvnw clean compile
./mvnw verify
./mvnw jacoco:report
```

Además, debe:

1. Ejecutar la prueba focalizada de la clase o flujo modificado cuando exista y comunicar su
   resultado; `verify` no sustituye explicar cuál fue la prueba específica.
2. Para endpoints, eventos, workers o integraciones modificados, comprobar el caso exitoso y los
   errores esperables (validación y fallo de servidor/red).
3. Revisar `git diff origin/develop...HEAD`, `git status` y los reportes generados cuando un gate
   falle. Debe corregir el código o los tests, nunca las reglas, umbrales o supresiones de calidad.
4. Informar de forma explícita los comandos ejecutados, sus resultados y cualquier verificación
   que no pudo realizarse, con su motivo. Un gate no ejecutado impide declarar la tarea lista.

Las skills disponibles para el agente son instrucciones de trabajo obligatorias cuando el pedido
coincide con su propósito: el agente debe leer su `SKILL.md` antes de actuar y seguirlo. Ninguna
skill reemplaza este gate de calidad ni las instrucciones inviolables de este archivo. El agente
**nunca** ejecuta `git push`: una persona revisa la evidencia y publica la rama remota.
