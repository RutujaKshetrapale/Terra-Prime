export interface CreateCheckoutDto {
  orderId: string;
  customerId: string;
  amountCents: number;
  couponCode?: string;
}

export interface CheckoutSessionResponse {
  sessionId: string;
  orderId: string;
  status: string;
}
