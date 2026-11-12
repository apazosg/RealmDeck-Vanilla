# Preparación para trabajo agéntico — Fase 3

## Alcance y criterio

Evaluación del árbol de trabajo al 2026-11-12: código base `1d2d7de` y documentación local creada en Fase 2. Se evalúa si un agente puede localizar contexto, distinguir requisitos de observaciones, acotar un cambio y elegir una verificación pertinente. No se han implementado mejoras ni creado un backlog temporal; corresponde a la Fase 4.

La existencia de instrucciones no demuestra que un agente las siga ni que todos los flujos funcionen. Tampoco se exige validar hardware, servicios o toda la suite para cualquier edición documental. La auditoría técnica y los resultados locales se registran en [code-quality.md](code-quality.md).

## Capacidades disponibles

| Dimensión | Estado observado y evidencia | Límite de la evaluación |
|---|---|---|
| Entrada y mapa | [AGENTS principal](../AGENTS.md) enlaza componentes, guías y specs; instrucciones locales en [Rust](../native/forever-patcher/AGENTS.md) y [backend](../services/backend/AGENTS.md). | La orientación está presente en este árbol de trabajo; la documentación nueva aún no forma parte de un commit. No se ha ensayado un checkout nuevo ni una sesión de otro agente de extremo a extremo. |
| Arquitectura y dominio | [Arquitectura](../docs/architecture/overview.md), [datos](../docs/architecture/data-model.md), [integraciones](../docs/architecture/integrations.md) y [reglas](../docs/domain/business-rules.md) identifican fronteras Android/Wine/JNI/backend. | Son un mapa estático, no evidencia de compatibilidad de todos los artefactos o dispositivos. |
| Especificación y trazabilidad | [Catálogo SDD](../specs/README.md) con siete baselines, fuentes, escenarios y pruebas; plantillas Specification/Design/Tasks en un único punto. | Las baselines no son requisitos nuevos aprobados. Un cambio futuro necesita concretar su resultado y resolver ambigüedades relevantes, sin repetir decisiones ya tomadas. |
| Verificación seleccionable | [Guía de pruebas](../docs/development/testing.md) diferencia JVM, instrumentación, Rust y TypeScript; descubrimiento offline de tareas Gradle exitoso en Fase 2. | Descubrir tareas o compilar no certifica el resultado funcional del juego, GPU, red ni autenticación. Véanse resultados efectivamente ejecutados en la auditoría técnica. |
| Convenciones | [Guía](../docs/development/conventions.md), `.editorconfig`, configuración Gradle/TypeScript y lockfiles permiten seguir patrones existentes. | Configuración declarada no equivale a cumplimiento comprobado de todo el árbol ni a un pipeline automático activo. |
| Operaciones y alcance | [AGENTS](../AGENTS.md#operaciones-con-consecuencias) y [despliegue](../docs/development/deployment.md) describen firma, publicación, variables y el borrado remoto que realiza la sincronización ADB. | Documentar efectos no autoriza ejecutarlos; el encargo actual es auditoría, no instalación, publicación ni corrección. No se añaden confirmaciones para trabajo local ya autorizado. |
| Calidad de evidencia | [Etiquetas y matriz de dispositivos](../docs/domain/compatibility-evidence.md) separan implementado, verificado, reportado, inferido y pendiente. | No convierten reportes de un dispositivo/artefacto en soporte universal ni resuelven por sí solos discrepancias históricas. |

## Hallazgos de preparación

Se usan las mismas escalas de [severidad, confianza, prioridad y esfuerzo](code-quality.md#lectura-de-hallazgos). Cada recomendación es una propuesta, no una tarea autorizada ni una condición oculta para usar el proyecto.

| ID | Hallazgo | Severidad | Prioridad |
|---|---|---|---|
| AR-001 | Sin workflow de validación versionado localizado | Media | P2 |
| AR-002 | Toolchain del build JNI dependiente del entorno | Baja | P3 |
| AR-003 | Documentos históricos aún contradicen el flujo actual | Baja | P3 |
| AR-004 | Sin instantánea versionada del grafo de dependencias Gradle | Baja | P3 |

### AR-001 — Sin workflow de validación versionado localizado

| Campo | Evaluación |
|---|---|
| Categoría | Automatización y referencia común de validación |
| Estado | Ausencia observada en el repositorio; riesgo sustentado, no ausencia demostrada de CI externo |
| Severidad / confianza | Media / alta sobre el inventario |
| Ubicación | Inventario `git ls-files`; [guía de pruebas](../docs/development/testing.md); [`package.json`](../services/backend/package.json) y [AGENTS](../AGENTS.md#tecnologías-y-comandos) para comprobaciones existentes |
| Evidencia | No se localizaron archivos versionados en `.github/workflows/`, `.circleci/` ni nombres convencionales Jenkins/GitLab/Azure/Bitbucket/Travis/Cloud Build. Hay comandos locales documentados, pero no una definición versionada que los ejecute automáticamente. No se inspeccionó la configuración de servicios externos. |
| Impacto | Dos agentes pueden seleccionar comprobaciones diferentes sin una ejecución compartida que deje constancia de regresiones. El fallo Rust CQ-001 muestra por qué disponer de un comando no equivale a tener una comprobación operativa. |
| Recomendación | Versionar, cuando se autorice, una ejecución automatizada mínima de comprobaciones existentes y pertinentes. Resolver CQ-001 si se incluye la suite Rust. No añadir herramientas, cobertura objetivo, aprobaciones ni reglas de bloqueo por el mero hecho de automatizar. |
| Esfuerzo / prioridad | Medio / P2 |
| Validación propuesta | Una ejecución en el entorno definido debe registrar comandos/resultados y distinguir pruebas omitidas de aprobadas. Confirmar previamente si ya existe automatización externa que convenga representar, no duplicarla por suposición. |

### AR-002 — Toolchain del build JNI dependiente del entorno

| Campo | Evaluación |
|---|---|
| Categoría | Reproducibilidad nativa y bootstrap |
| Estado | Riesgo sustentado; no se reprodujo diferencia entre builds |
| Severidad / confianza | Baja / alta sobre selección de herramientas; impacto entre versiones no comprobado |
| Ubicación | [`build_forever_patcher.sh:5–19`](../tools/build_forever_patcher.sh#L5-L19), [requisitos](../docs/development/getting-started.md), [`Cargo.lock`](../native/forever-patcher/Cargo.lock) |
| Evidencia | El script acepta NDK por variables y, si faltan, elige el directorio de mayor versión del SDK. Usa el host `linux-x86_64`. `cargo build --locked` fija dependencias, no el compilador; no se localizó `rust-toolchain` o `rust-toolchain.toml` versionado ni una versión Rust concreta en la guía. |
| Impacto | Agentes con SDKs o instalaciones Rust diferentes pueden invocar compiladores distintos para generar el JNI. No se demuestra incompatibilidad ni que el binario actual sea incorrecto. |
| Recomendación | Registrar las versiones de Rust y NDK de una construcción JNI efectivamente verificada y usarlas de forma explícita al reproducirla. No elegir aquí una versión arbitraria ni cambiar el selector sin evidencia. |
| Esfuerzo / prioridad | Pequeño / P3 |
| Validación propuesta | Registrar toolchains y comando de una construcción limpia autorizada; contrastar ABI, carga JNI y flujo afectado en el entorno correspondiente. No exigir igualdad byte a byte sin haber definido antes ese objetivo. |

La diferencia entre NDK 24 para el shim no-OpenGL y NDK 27.3 declarado por Gradle tiene usos documentados distintos; **no es por sí misma un hallazgo de incompatibilidad**. Los hashes de componentes descargados y las verificaciones del staging Mali son controles ya existentes, no carencias que haya que reinventar.

### AR-003 — Documentos históricos aún contradicen el flujo actual

| Campo | Evaluación |
|---|---|
| Categoría | Consistencia documental y selección de contexto |
| Estado | Inconsistencia observada, ya advertida por la documentación de Fase 2 |
| Severidad / confianza | Baja / alta |
| Ubicación | [`README.md:148–149`](../README.md#L148-L149), [`README.md:241`](../README.md#L241), [plan de diagnóstico](../.agents/planning/classic-forever-diagnosis-plan.md), [evidencia y discrepancias](../docs/domain/compatibility-evidence.md) |
| Evidencia | El README y el plan histórico describen acciones manuales y ausencia de staging automático de login Classic; el código actual sí escribe `login.txt` al preparar el lanzamiento. El README también lista el self-updater como eliminado aunque `AppUpdater` sigue integrado. La documentación nueva identifica esas diferencias y evita tratar el plan como instrucción vigente. |
| Impacto | Un agente que empiece únicamente por un párrafo histórico puede trabajar sobre un flujo desfasado. El mapa AGENTS y la matriz de evidencia reducen este riesgo: no faltan instrucciones actuales ni se declara obsoleta toda la documentación histórica. |
| Recomendación | Cuando se autorice actualizar esos documentos, corregir solo las afirmaciones vigentes contradictorias y delimitar el carácter histórico del plan, conservando fechas y resultados reportados. No reescribir antecedentes ni convertir pruebas parciales en soporte confirmado. |
| Esfuerzo / prioridad | Pequeño / P3 |
| Validación propuesta | Contrastar esos párrafos con `prepareLaunch`, la integración `AppUpdater` y los reportes fechados; comprobar que una lectura desde README o AGENTS conduce a la misma descripción del comportamiento actual. |

### AR-004 — Sin instantánea versionada del grafo de dependencias Gradle

| Campo | Evaluación |
|---|---|
| Categoría | Trazabilidad de resolución de dependencias Android |
| Estado | Limitación observada; no se ha demostrado una resolución distinta ni un fallo de build |
| Severidad / confianza | Baja / alta sobre la ausencia de locks; el impacto de una divergencia es condicional |
| Ubicación | [`libs.versions.toml`](../gradle/libs.versions.toml), [`settings.gradle.kts:14–19`](../settings.gradle.kts#L14-L19), inventario de archivos versionados |
| Evidencia | Existe catálogo de versiones directas y repositorios declarados. No se localizaron `gradle.lockfile` ni locks de configuraciones en `dependency-locks/`. Los lockfiles npm y Cargo sí están versionados. La ausencia de locks Gradle no basta para afirmar que las versiones transitivas actuales varíen. |
| Impacto | No hay una instantánea versionada del grafo resuelto con la que comparar una discrepancia entre entornos. Esta sesión no ha reconstruido desde caché vacía ni observado deriva de dependencias. |
| Recomendación | Ante una necesidad concreta de reproducir o comparar resoluciones, registrar primero el grafo y evaluar locking de las configuraciones necesarias; no actualizar dependencias ni añadir otra plataforma de gestión como parte de esta auditoría. |
| Esfuerzo / prioridad | Medio si se adopta locking / P3 |
| Validación propuesta | Comparar el grafo resuelto en los entornos definidos; si se autoriza locking, comprobar que se respetan las resoluciones registradas y que el flujo de actualización es explícito. No usar el build offline con caché existente como prueba de bootstrap limpio. |

## Verificación y conclusión

Se contrastaron instrucciones, catálogo de specs, guías, selección de toolchain e inventario de automatización/locks. La búsqueda versionada no encontró los workflows/locks indicados; no se consultaron configuraciones de CI externas. Los resultados ejecutados —28 pruebas JVM, 15 Rust seleccionadas, typecheck correcto y suite Rust completa bloqueada— están detallados con comandos en [la auditoría técnica](code-quality.md#verificación-ejecutada-en-esta-fase).

Se comprobaron enlaces y referencias de estos dos informes, formato Markdown y alcance del diff. No se repitió el descubrimiento de tareas Gradle exitoso de Fase 2 ni se añadieron scripts de comprobación al repositorio.

**Conclusión:** el árbol actual permite iniciar cambios agénticos acotados con contexto y un flujo SDD utilizables. No permite afirmar validación automática integral, bootstrap limpio reproducido o compatibilidad universal. La suite Rust tiene un bloqueo concreto (CQ-001); la verificación backend es más limitada que sus contratos (CQ-004). Son límites visibles, no nuevos gates para trabajar. No se modificaron código, pruebas, dependencias ni documentación anterior; únicamente se añadieron los dos informes de auditoría. La documentación permanece sin commit, como al terminar Fase 2, y no se realizó publicación alguna.
