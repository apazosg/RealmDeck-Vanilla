# Diseño — corrección BL-002

La identidad del watcher es un token interno por ruta absoluta normalizada de raíz. Un bloqueo compartido corto serializa staging, limpieza explícita y la validación más borrado terminal del watcher. La entrada del registro solo existe mientras hay un watcher vigente; sustituirla cancela el `Job` anterior, pero la comprobación del token sigue siendo necesaria porque cancelar no revierte una limpieza ya iniciada. Para regresiones deterministas, el staging interno acepta reloj inyectable y devuelve el `Job`; no añade opciones públicas.

`prepareLaunch` mantiene la limpieza estricta al principio y conserva el trabajo existente de descarga y contenedor. Solo después de que el contenedor esté listo escribe el login del vault elegido e inicia su plazo de vigilancia, inmediatamente antes de retornar.

Las tres regresiones JVM usan la ruta productiva de staging/vigilancia y raíces temporales. El test de propiedad detiene A en su comprobación del vencimiento, reemplaza con B, libera A, y espera su terminación antes de comprobar que B sigue presente; el test de señal espera el reloj inicial, invocado después de borrar el log previo, antes de crear `Hotfix.log`. Se cubren además timeout y cleanup explícito sin credenciales reales. No se introduce dependencia de pruebas ni configuración pública.

## Fuera de alcance

UI, flujo de lanzamiento JNI/Rust, autenticación del cliente/servidor, instalación/publicación del APK y ejecución en dispositivo.
