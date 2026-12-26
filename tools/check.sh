#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

# Cargo is commonly installed here even when a non-interactive shell omits it.
if [[ -d "$HOME/.cargo/bin" ]]; then
  PATH="$HOME/.cargo/bin:$PATH"
  export PATH
fi

printf '%s\n' '=== Validation environment ==='
printf 'OS: %s\n' "$(uname -srm)"
printf 'Java: '; java -version 2>&1 | head -n 1
printf 'Gradle wrapper: '; grep -o 'gradle-[^/]*-bin.zip' gradle/wrapper/gradle-wrapper.properties
printf 'Node: '; node --version
printf 'npm: '; npm --version
printf 'Rust: '; rustc --version
printf 'Cargo: '; cargo --version

printf '\n%s\n' '=== JVM unit tests ==='
./gradlew :realmdeck-forever:testModernDebugUnitTest \
  --tests 'app.gamenative.ui.screen.wow.BattleNetSignInTest' \
  --tests 'app.gamenative.ui.screen.wow.WowClientDownloaderTest' \
  --tests 'app.gamenative.ui.screen.wow.WowGraphicsProfileTest' \
  --tests 'app.gamenative.ui.screen.wow.assistant.AssistantBridgeLabTest' \
  --tests 'app.gamenative.ui.screen.wow.assistant.AssistantActionMemoryTest' \
  --tests 'app.gamenative.ui.screen.wow.assistant.AssistantActionContinuationTest' \
  --tests 'app.gamenative.utils.AppUpdaterTest'

printf '\n%s\n' '=== Rust core tests ==='
cargo test --manifest-path native/forever-patcher/core/Cargo.toml --locked -- --nocapture

printf '\n%s\n' '=== Backend typecheck and contract tests ==='
(cd services/backend && npm run typecheck && npm test)
node tools/assistant-lab/run.mjs --regression
