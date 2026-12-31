from decimal import Decimal
from typing import Optional

from fastapi import APIRouter, Path, Query
from pydantic import BaseModel, Field

router = APIRouter(prefix="/api/v1/invoices")


class CreateInvoiceRequest(BaseModel):
    customer_id: str = Field(..., min_length=1)
    amount: Decimal
    currency: str = "USD"
    memo: Optional[str] = None


class InvoiceResponse(BaseModel):
    invoice_id: str
    customer_id: str
    amount: Decimal
    status: str


@router.post("", response_model=InvoiceResponse)
async def create_invoice(payload: CreateInvoiceRequest) -> InvoiceResponse:
    return InvoiceResponse(
        invoice_id="inv-1",
        customer_id=payload.customer_id,
        amount=payload.amount,
        status="OPEN",
    )


@router.get("/{invoice_id}")
def get_invoice(
    invoice_id: str = Path(...),
    include_lines: bool = Query(False),
) -> InvoiceResponse:
    return InvoiceResponse(
        invoice_id=invoice_id,
        customer_id="cust-1",
        amount=Decimal("10.00"),
        status="OPEN",
    )
