"""支付通道抽象与工厂。

商用接入真实通道时实现对应 Provider 并在 .env 切换 PAY_PROVIDER：
- wechat: 微信支付 API v3（Native 下单 → 二维码链接）
- alipay: 支付宝电脑网站支付
当前仅 dummy 实现（直接跳转占位页，回调即可发放权益），保证全链路可测。
"""
import abc
from dataclasses import dataclass

from ...config import get_settings
from ...models import Order


@dataclass
class CreatePaymentResult:
    pay_url: str
    provider_order_id: str


class PaymentProvider(abc.ABC):
    name: str = "base"

    @abc.abstractmethod
    async def create_payment(self, order: Order) -> CreatePaymentResult: ...

    @abc.abstractmethod
    async def verify_callback(self, payload: dict) -> tuple[str, bool, int]:
        """返回 (order_id, paid, amount_cents)。验签失败抛 ValueError。"""


class DummyProvider(PaymentProvider):
    """测试/演示用：create 返回占位支付页；回调接受 {"order_id": "..."} 即视为支付成功。"""

    name = "dummy"

    async def create_payment(self, order: Order) -> CreatePaymentResult:
        base = get_settings().pay_notify_base or "http://localhost:8000"
        return CreatePaymentResult(
            pay_url=f"{base}/pay/dummy?order_id={order.id}",
            provider_order_id=f"dummy_{order.id}",
        )

    async def verify_callback(self, payload: dict) -> tuple[str, bool, int]:
        order_id = str(payload.get("order_id") or "")
        if not order_id:
            raise ValueError("missing order_id")
        return order_id, True, int(payload.get("amount_cents", 0))


class WechatPayProvider(PaymentProvider):
    """微信支付 Native（API v3）占位实现。接入时补齐证书加载与签名。"""

    name = "wechat"

    def _ensure_config(self) -> None:
        s = get_settings()
        if not (s.wechat_pay_mch_id and s.wechat_pay_app_id and s.wechat_pay_api_v3_key):
            raise NotImplementedError("微信支付未配置：请在 .env 填写 WECHAT_PAY_* 后重启")

    async def create_payment(self, order: Order) -> CreatePaymentResult:
        self._ensure_config()
        raise NotImplementedError("微信支付通道待接入：实现 Native 下单并返回 code_url")

    async def verify_callback(self, payload: dict) -> tuple[str, bool, int]:
        self._ensure_config()
        raise NotImplementedError("微信支付回调验签待接入：API v3 平台证书验签 + AES-GCM 解密")


class AlipayProvider(PaymentProvider):
    """支付宝电脑网站支付占位实现。"""

    name = "alipay"

    def _ensure_config(self) -> None:
        s = get_settings()
        if not s.alipay_app_id:
            raise NotImplementedError("支付宝未配置：请在 .env 填写 ALIPAY_* 后重启")

    async def create_payment(self, order: Order) -> CreatePaymentResult:
        self._ensure_config()
        raise NotImplementedError("支付宝通道待接入：实现统一下单并返回支付跳转 URL")

    async def verify_callback(self, payload: dict) -> tuple[str, bool, int]:
        self._ensure_config()
        raise NotImplementedError("支付宝异步通知验签待接入：RSA2 验签")


def get_payment_provider() -> PaymentProvider:
    name = get_settings().pay_provider
    providers = {p.name: p for p in (DummyProvider(), WechatPayProvider(), AlipayProvider())}
    if name not in providers:
        raise ValueError(f"未知支付通道: {name}")
    return providers[name]
