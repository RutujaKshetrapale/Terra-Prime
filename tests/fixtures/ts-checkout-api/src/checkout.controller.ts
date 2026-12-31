export interface CreateCheckoutDto {
  orderId: string;
  amountCents: number;
  coupon?: string;
}

export interface CheckoutResponse {
  sessionId: string;
  status: string;
}

@Controller("api/v1/checkout")
export class CheckoutController {
  @Post("sessions")
  async create(@Body() body: CreateCheckoutDto): Promise<CheckoutResponse> {
    await fetch("https://payments.internal/api/v1/payments", { method: "POST" });
    return { sessionId: "chk-1", status: "CREATED" };
  }

  @Put("sessions/:sessionId")
  update(@Param("sessionId") sessionId: string): Promise<CheckoutResponse> {
    return this.httpService.patch(`https://billing.internal/api/v1/invoices/${sessionId}`);
  }
}
