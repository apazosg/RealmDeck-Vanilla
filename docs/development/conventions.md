# Convenciones de desarrollo

Guía breve basada en la configuración versionada, no en preferencias supuestas. El alcance del proyecto y las limitaciones de soporte están en el [README](../../README.md).

## Android/Kotlin

- El único módulo Android incluido por `settings.gradle.kts` es `:app`; Rust y backend tienen builds separados. Configuración de variantes y dependencias Android en [app/build.gradle.kts](../../app/build.gradle.kts) y [gradle/libs.versions.toml](../../gradle/libs.versions.toml).
- El código Kotlin usa Kotlinter 5.0.1 con estilo `android_studio`; `.editorconfig` define UTF-8, newline final, espacios finales eliminados y longitud máxima de 140 caracteres. No infieras una regla distinta de las opciones explícitas.
- La app compila contra SDK 36, apunta a Java/Kotlin 17 y la variante `modern` filtra `arm64-v8a` (minSdk 29, targetSdk 36). Los `.so` empaquetados se mantienen bajo `app/src/main/jniLibs/arm64-v8a/` y `app/src/modern/jniLibs/arm64-v8a/`.
- La configuración de lint excluye `ExtraTranslation`; no elimines ni amplíes esa excepción sin un cambio deliberado y evidencia de configuración.

### UI/Compose

- **Criterio permanente de estilo visual:** los componentes similares (selectores y desplegables, botones, diálogos, tarjetas y campos de texto) comparten un estilo y un único composable reutilizable por tipo, con el mismo radio, borde, altura, colores, tipografía y tratamiento de capas y superposiciones. Extrae o amplía el componente compartido en vez de crear variantes aisladas. Documenta cualquier patrón visual nuevo e intencionado en la especificación afectada.

## Backend TypeScript

- `services/backend/package.json` define ES modules y los comandos `typecheck`, `build` y `test`; `tsconfig.json` activa `strict`, `exactOptionalPropertyTypes` y `noUncheckedIndexedAccess`.
- Los handlers viven en `services/backend/api/`; lógica compartida observada para addons en `services/backend/src/addons.ts`. Conserva el límite entre rutas y lógica compartida.
- Versiones reproducibles mediante `package-lock.json` y `npm ci`. `npm test` compila y ejecuta los contratos de búsqueda de add-ons con `node:test`, sin servicios reales; no es una suite integral del backend.

## Patcher Rust

- El crate de integración `native/forever-patcher` produce `cdylib` JNI y depende del crate `core`; los Cargo.lock versionados fijan dependencias.
- Contrato funcional, procedencia y límites están descritos en el README del patcher. No generalices sus capacidades más allá de ese contrato.

## Documentación y evidencia

Usa Markdown en español en estas guías y enlaces relativos al código real. Distingue expresamente **Implementado (inspección estática)**, **Verificado en ejecución** (solo con evidencia de una ejecución concreta), **Reportado**, **Inferido**, **Pendiente** e **Inconsistente**. La lectura de código/configuración no equivale a ejecutar ni verificar el comportamiento. No presentes un comando documentado como ejecutado.
