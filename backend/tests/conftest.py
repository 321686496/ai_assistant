"""pytest 配置：在 import app 前设置测试环境变量。"""
import os
import sys
import tempfile
from pathlib import Path

_TMP = tempfile.mkdtemp(prefix="ai_iv_test_")
os.environ.setdefault("DATABASE_URL", f"sqlite+aiosqlite:///{_TMP}/test.db")
os.environ.setdefault("DATA_DIR", _TMP)
os.environ.setdefault("JWT_SECRET", "test-secret-0123456789")
os.environ.setdefault("ANSWER_TRIGGER_SILENCE_MS", "50")
os.environ.setdefault("ANSWER_COOLDOWN_MS", "200")
os.environ.setdefault("SESSION_KEEPALIVE_SEC", "2")
os.environ.setdefault("ADMIN_EMAIL", "admin@test.com")
os.environ.setdefault("ADMIN_PASSWORD", "admin12345")
os.environ.setdefault("LLM_API_KEY", "test-key")
os.environ.setdefault("DASHSCOPE_API_KEY", "test-key")

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
