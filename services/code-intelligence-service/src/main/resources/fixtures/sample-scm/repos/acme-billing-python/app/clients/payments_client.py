import httpx

PAYMENTS_API_URL = "https://payments.internal/api/v1/payments"


async def submit_payment_charge(order_id: str, amount_cents: int) -> dict:
    async with httpx.AsyncClient() as client:
        response = await client.post(
            PAYMENTS_API_URL,
            json={"orderId": order_id, "amount": amount_cents / 100, "currency": "USD"},
        )
        return response.json()
