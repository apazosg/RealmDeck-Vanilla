# Tareas — corrección BL-002

- [x] Serializar propiedad del watcher por raíz; invalidar/cancelar al reemplazar o limpiar y condicionar el borrado a la propiedad actual.
- [x] Mover staging y comienzo del watcher al final de `prepareLaunch`, tras descarga y preparación/verificación del contenedor.
- [x] Añadir tres regresiones JVM focalizadas; bloquear A en su comprobación de vencimiento para reemplazar con B antes de liberar y hacer determinista el arranque del watcher para `Hotfix.log`.
- [x] Ejecutar prueba focalizada y `assembleModernDebug` offline; inspeccionar XML, APK y diff. No ejecutar en dispositivo ni reconstruir JNI.
- [x] Actualizar evidencia BL-002 con resultados y límites efectivamente verificados.
