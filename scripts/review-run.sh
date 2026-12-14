#!/bin/sh
# Запуск рецензента. $1 — файл итога, $2 — журнал работы, $3 — запрос.
# Рецензент — $REVIEWER: codex (по умолчанию) или grok (когда у codex исчерпан лимит). Оба — только
# чтение репозитория. Корень репозитория — $ROOT (по умолчанию — каталог выше scripts/).
# У grok итог в выводе склеен с промежуточными репликами, поэтому он начинает итог маркером, а в файл
# идёт текст после последнего маркера; маркера нет — провал.
# Настройка: CODEX_MODEL (gpt-6.3-astra), CODEX_EFFORT (medium), GROK_MODEL (grok-4.7-build-fast), GROK_EFFORT (high).
# Модель codex задаётся явно: без -m codex exec берёт не модель из ~/.codex/config.toml, а gpt-6.1-sol.
set -eu
OUT=$1; LOG=$2; PROMPT=$3
ROOT=${ROOT:-$(cd "$(dirname "$0")/.." && pwd)}
mkdir -p "$(dirname "$OUT")"
case "${REVIEWER:-codex}" in
codex)
  # < /dev/null обязателен: без него codex ждёт stdin.
  exec codex exec -C "$ROOT" -s read-only -m "${CODEX_MODEL:-gpt-6.3-astra}" -c "model_reasoning_effort=\"${CODEX_EFFORT:-medium}\"" \
    -o "$OUT" "$PROMPT" > "$LOG" 2>&1 < /dev/null
  ;;
grok)
  MARK='===ИТОГ==='
  grok -p "$PROMPT

Итоговый ответ начни с отдельной строки $MARK; всё после неё — текст ответа (первая строка после маркера — вердикт, как просит запрос)." \
    --cwd "$ROOT" --permission-mode plan -m "${GROK_MODEL:-grok-4.7-build-fast}" \
    --reasoning-effort "${GROK_EFFORT:-high}" --output-format json > "$LOG" 2> "$LOG.err" < /dev/null
  python3 -I -c '
import json, sys
log, out, mark = sys.argv[1:4]
text = json.load(open(log, encoding="utf-8"))["text"]
if mark not in text:
    sys.exit("нет маркера итога в ответе grok")
body = text.rsplit(mark, 1)[1].strip() + "\n"
open(out, "w", encoding="utf-8").write(body)
' "$LOG" "$OUT" "$MARK"
  ;;
*)
  echo "REVIEWER: codex или grok" >&2
  exit 2
  ;;
esac
