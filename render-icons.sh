#!/usr/bin/env bash
# Общий запуск генератора иконок: аддоны могут лежать отдельно от проекта сайта.
set -euo pipefail

if [ "$#" -lt 2 ]; then
  echo "Укажите папку аддона и предметы: render-icons.sh <папка> <id…> --out <папка>" >&2
  exit 2
fi

if [ -n "${TFC_CLI:-}" ]; then
  [ -f "$TFC_CLI" ] || { echo "TFC_CLI: не найден файл $TFC_CLI" >&2; exit 1; }
  command -v node >/dev/null || { echo "Для TFC_CLI нужен Node.js в PATH" >&2; exit 1; }
  exec node "$TFC_CLI" render "$@"
fi

if command -v tfc >/dev/null; then
  exec tfc render "$@"
fi

# Опциональный fallback: суперпроект (если аддон лежит как tools/ подмодуль tfc-plans).
# Не падаем, если суперпроекта нет — аддон может жить самостоятельно.
HELPER_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
SUPERPROJECT=$(git -C "$HELPER_DIR" rev-parse --show-superproject-working-tree 2>/dev/null || true)
if [ -n "$SUPERPROJECT" ] && [ -f "$SUPERPROJECT/cli/tfc.mjs" ]; then
  exec node "$SUPERPROJECT/cli/tfc.mjs" render "$@"
fi

echo "Не найден tfc в PATH. Установите программу с командой render или задайте TFC_CLI — полный путь к cli/tfc.mjs; TFC_SCRIPTS_DIR — путь к установленному tfc-scripts." >&2
exit 1
