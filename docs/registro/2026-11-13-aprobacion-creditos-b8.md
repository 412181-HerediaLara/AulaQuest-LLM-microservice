# Aprobación del alcance de Créditos B8

El 12 de noviembre de 2026, `412785-Tejerina-Ridder` (G03) pidió implementar MANAGED, finalidad de órdenes y retiro de Créditos de Mercado. La instrucción autorizó explícitamente «modificar código, crear migraciones y contratos, ejecutar tests y dejar los cambios commiteados localmente». Esta nota registra el alcance de la autorización para la PR #497 según CLAUDE.md §3.

- **Flyway.** La migración V244 ajusta los constraints de órdenes y asignaciones para admitir las disposiciones terminales y el retiro. Agrega una tabla de disposiciones inmutables, la fecha de restricción y los triggers que protegen los derechos retirados y registran esa fecha.
- **Contrato HTTP.** Autoriza registrar checkpoints y diagnosticar y activar MANAGED, cerrar una orden sin entrega y consultar su prueba, retirar Créditos tras una entrega, y ampliar de forma aditiva las lecturas V2 y la posición de las compras.
- **Autorización humana.** Para los comandos de activación y retiro, el alcance aprobado exige un ADMIN institucional. Se conserva esa exigencia como condición adicional al permiso efectivo `llm.budget-admin.write` y a la verificación del tenant.
- **Orden Flyway.** Modos por Función reserva versiones hasta V243. Si se conserva esa numeración, su serie debe entrar antes que V244. Confirmar el orden con el equipo antes del primer despliegue. Si Créditos debe salir primero, volver a asignar la próxima versión libre de `develop` antes de integrar y coordinar la serie de Modos por Función.

La autorización cubre implementación local. El despliegue y la habilitación del piloto requieren la coordinación descrita en el [runbook](../06-operacion-calidad-y-pruebas/piloto-b8-finalidad.md).

