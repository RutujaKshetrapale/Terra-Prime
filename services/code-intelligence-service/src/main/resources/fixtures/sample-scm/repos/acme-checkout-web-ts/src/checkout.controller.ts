import type { CheckoutSessionResponse, CreateCheckoutDto } from "./checkout.dto";

const PAYMENTS_ENDPOINT = "https://payments.internal/api/v1/payments";

@Controller("api/v1/checkout")
export class CheckoutController {
  @Post("sessions")
  async createSession(
    @Body() body: CreateCheckoutDto
  ): Promise<CheckoutSessionResponse> {
    await fetch(PAYMENTS_ENDPOINT, { method: "POST" });
    return { sessionId: "chk-1", orderId: body.orderId, status: "CONFIRMED" };
  }

  @Get("sessions/:sessionId")
  async getSession(
    @Param("sessionId") sessionId: string
  ): Promise<CheckoutSessionResponse> {
    await this.httpService.get(`https://billing.internal/api/v1/invoices/${sessionId}`);
    return { sessionId, orderId: "ord-1", status: "CONFIRMED" };
  }
}
