# HD graphics verification

1. HD2: derive manifest from the official index and HTTP lengths; test resume, integrity and space with fake data.
2. HD3–4: exercise reversible file changes and exact checks in temporary directories.
3. HD1: connect settings, document usage and run Vanilla modern debug JVM tests and release Kotlin compilation offline. Device verification is separate.

Verified locally: all 18 distinct manifest entries matched the v1.2.7 index and HTTP Content-Length headers. `./gradlew :realmdeck-vanilla:testModernDebugUnitTest --offline` reported 517 tests, 2 skipped, no errors or failures, including three passing HD tests. `./gradlew :realmdeck-vanilla:compileModernReleaseKotlin --offline` passed. Full downloads, modal interaction and activation on Android remain unverified.
