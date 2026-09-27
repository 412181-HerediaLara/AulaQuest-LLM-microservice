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
