#!/usr/bin/env bash
# 备份脚本：数据库（postgres pg_dump 优先，SQLite 走 .backup 快照）+ 面试音频
# 用法：cd deploy && bash backup.sh   （建议 crontab 每日一次）
#   crontab 示例（每天 03:30）：30 3 * * * cd /path/to/ai_interview_assistant/deploy && bash backup.sh >> backups/cron.log 2>&1
set -euo pipefail
cd "$(dirname "$0")"

STAMP="$(date +%Y%m%d_%H%M%S)"
WORK="backups/tmp_${STAMP}"
KEEP=30   # 保留最近 30 份
mkdir -p "$WORK"

# ---------- 1) 数据库 ----------
if [ -n "$(docker compose ps -q postgres 2>/dev/null)" ]; then
  echo "[db] pg_dump postgres ..."
  docker compose exec -T postgres pg_dump -U ai -d ai_interview -Fc > "$WORK/db.pgdump"
else
  echo "[db] postgres 未运行，尝试 SQLite 快照 ..."
  docker compose exec -T backend python - <<'PY'
import os, sqlite3
url = os.environ.get("DATABASE_URL", "")
if url.startswith("sqlite"):
    src = sqlite3.connect(url.split("///", 1)[1])
    dst = sqlite3.connect("/app/data/_backup_snapshot.db")
    src.backup(dst)
    dst.close(); src.close()
    print("sqlite backup ok")
else:
    print("no sqlite database to snapshot")
PY
  if docker compose cp backend:/app/data/_backup_snapshot.db "$WORK/db.sqlite" 2>/dev/null; then
    docker compose exec -T backend rm -f /app/data/_backup_snapshot.db
  fi
fi

# ---------- 2) 面试音频 ----------
if [ -d data/app/audio ]; then
  echo "[audio] 打包面试录音 ..."
  tar -czf "$WORK/audio.tar.gz" -C data/app audio
fi

# ---------- 3) 打包与轮转 ----------
tar -czf "backups/backup_${STAMP}.tar.gz" -C backups "tmp_${STAMP}"
rm -rf "$WORK"
ls -1t backups/backup_*.tar.gz 2>/dev/null | tail -n +"$((KEEP + 1))" | xargs -r rm -f
echo "[done] backups/backup_${STAMP}.tar.gz"
