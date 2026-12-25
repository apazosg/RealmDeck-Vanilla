# Diseño de 009

## Solución mínima

`services/backend/public/index.html` contiene la landing: HTML semántico, CSS responsive e ilustraciones SVG inline. No incorpora JavaScript, framework, dependencias, endpoints ni formularios nuevos. Su fuente permanece en el directorio `public/` existente del backend; no cambia su configuración de despliegue.

Para la publicación autorizada se copia únicamente el HTML a un staging externo al repositorio, en `/tmp/opencode/`, y se despliega como proyecto estático separado en Vercel. Así no se publican cambios pendientes del backend ni sus archivos de entorno. El dominio raíz `realmdeck.fyi` apunta al nuevo sitio; se conservan los registros de correo, NS y demás registros ajenos a la web.

Las descargas y enlaces apuntan a los repositorios públicos `apazosg/Realmdeck-Android` y `apazosg/RealmDeck-Vanilla`. No se copia documentación técnica interna a la landing. Desde la actualización autorizada del 25 de diciembre de 2026, la página presenta ambos builds y puede mencionar Vanilla 1.12/OctoWoW y los perfiles Classic Forever y Forever Plus; esto no altera la app.

## Verificación y límites

AC-01–AC-04 se verifican con inspección, búsqueda de contenido excluido y Chromium/CDP en móvil y escritorio. Los scripts y capturas de comprobación se guardaron fuera del repositorio en `/tmp/opencode/`; no se añaden tests ni herramientas al proyecto.

No hay migraciones ni cambios de datos, credenciales o API. El proyecto Vercel `realmdeck-website` sirve `realmdeck.fyi`; el acceso HTTPS anónimo devolvió HTTP 200 con certificado válido y HTML idéntico al local. En Porkbun sólo se sustituyó el parking del apex por dos registros A, sin tocar correo ni otros registros. Ver [despliegue](../../docs/development/deployment.md#web-pública).
