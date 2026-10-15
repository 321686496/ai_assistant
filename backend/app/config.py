"""全局配置：从 .env 读取，全代码零硬编码密钥。"""
from functools import lru_cache
from pathlib import Path

from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_file=".env", env_file_encoding="utf-8", extra="ignore")

    # 应用
    app_host: str = "0.0.0.0"
    app_port: int = 8000
    data_dir: Path = Path("./data")
    database_url: str = "sqlite+aiosqlite:///./data/ai_interview.db"
    cors_origins: str = "http://localhost:5173"

    # 鉴权
    jwt_secret: str = "change-me"
    jwt_expire_hours: int = 72
    registration_enabled: bool = True
    free_quota_minutes: int = 30
    free_report_credits: int = 3
    auth_ratelimit_per_min: int = 10

    # 初始管理员
    admin_email: str = "admin@example.com"
    admin_password: str = "change-me"
    admin_quota_minutes: int = 600
    admin_report_credits: int = 100

    # LLM（OpenAI 兼容）
    llm_base_url: str = "https://api.deepseek.com/v1"
    llm_api_key: str = ""
    llm_model: str = "deepseek-chat"
    llm_judge_model: str = ""
    llm_report_model: str = ""

    # Embedding
    embedding_base_url: str = ""
    embedding_api_key: str = ""
    embedding_model: str = "text-embedding-v4"

    # ASR：asr_provider=dashscope（百炼流式 WS）| rest（OpenAI 兼容 REST 文件转写）
    # rest 模式复用 LLM 的平台地址 llm_base_url 与 Key llm_api_key，模型名取 asr_model
    asr_provider: str = "dashscope"
    dashscope_api_key: str = ""
    dashscope_base_url: str = ""
    asr_model: str = "paraformer-realtime-v2"
    asr_language_hints: str = "zh,en"

    # 实时编排
    answer_trigger_silence_ms: int = 1200
    answer_cooldown_ms: int = 3000
    rag_top_k: int = 5
    rag_min_score: float = 0.30
    session_keepalive_sec: int = 30
    # 知识库检索模式：embedding=向量检索（需 Embedding 服务）；llm=大模型挑选（无需 Embedding）
    kb_retrieval_mode: str = "llm"

    # 支付
    pay_provider: str = "dummy"
    pay_notify_base: str = ""
    wechat_pay_mch_id: str = ""
    wechat_pay_app_id: str = ""
    wechat_pay_api_v3_key: str = ""
    wechat_pay_cert_serial: str = ""
    wechat_pay_private_key_path: str = ""
    alipay_app_id: str = ""
    alipay_private_key_path: str = ""
    alipay_public_key_path: str = ""

    # ---- 派生配置 ----
    @property
    def embedding_base_url_eff(self) -> str:
        return self.embedding_base_url or self.llm_base_url

    @property
    def embedding_api_key_eff(self) -> str:
        return self.embedding_api_key or self.llm_api_key

    @property
    def judge_model(self) -> str:
        return self.llm_judge_model or self.llm_model

    @property
    def report_model(self) -> str:
        return self.llm_report_model or self.llm_model

    @property
    def cors_origin_list(self) -> list[str]:
        return [o.strip() for o in self.cors_origins.split(",") if o.strip()]

    @property
    def asr_language_hint_list(self) -> list[str]:
        return [h.strip() for h in self.asr_language_hints.split(",") if h.strip()]

    def ensure_dirs(self) -> None:
        (self.data_dir / "audio").mkdir(parents=True, exist_ok=True)


@lru_cache
def get_settings() -> Settings:
    s = Settings()
    s.ensure_dirs()
    return s
