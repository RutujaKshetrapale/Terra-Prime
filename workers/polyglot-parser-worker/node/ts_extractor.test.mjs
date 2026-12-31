import test from "node:test";
import assert from "node:assert/strict";
import { extractTypeScriptFiles } from "./ts_extractor.mjs";

test("extracts NestJS controller endpoints, DTOs, and outbound HttpService/fetch call sites", () => {
  const files = [
    {
      path: "src/checkout.dto.ts",
      content: `
        export interface CreateCheckoutDto {
          orderId: string;
          amountCents: number;
          couponCode?: string;
        }
        export interface CheckoutSessionResponse {
          sessionId: string;
          status: string;
        }
      `,
    },
    {
      path: "src/checkout.controller.ts",
      content: `
        const PAYMENTS_URL = "https://payments.internal/api/v1/payments";

        @Controller("api/v1/checkout")
        export class CheckoutController {
          @Post("sessions")
          async createSession(@Body() body: CreateCheckoutDto): Promise<CheckoutSessionResponse> {
            await fetch(PAYMENTS_URL, { method: "POST" });
            return { sessionId: "s-1", status: "CREATED" };
          }

          @Get("sessions/:sessionId")
          getSession(@Param("sessionId") sessionId: string): Promise<CheckoutSessionResponse> {
            return this.httpService.get(\`https://billing.internal/api/v1/invoices/\${sessionId}\`);
          }
        }
      `,
    },
  ];

  const results = extractTypeScriptFiles(files);
  assert.equal(results.length, 2);

  const dtoFile = results.find((r) => r.file_path === "src/checkout.dto.ts");
  assert.equal(dtoFile.status, "PARSED");
  assert.equal(dtoFile.dtos.length, 2);
  assert.equal(dtoFile.dtos[0].properties.length, 3);
  assert.equal(dtoFile.dtos[0].properties[2].required, false);

  const ctrlFile = results.find((r) => r.file_path === "src/checkout.controller.ts");
  assert.equal(ctrlFile.status, "PARSED");
  assert.equal(ctrlFile.endpoints.length, 2);
  assert.equal(ctrlFile.endpoints[0].http_method, "POST");
  assert.equal(ctrlFile.endpoints[0].route_template, "/api/v1/checkout/sessions");
  assert.equal(ctrlFile.endpoints[0].request_dto, "CreateCheckoutDto");
  assert.equal(ctrlFile.endpoints[0].response_dto, "CheckoutSessionResponse");
  assert.equal(ctrlFile.endpoints[1].route_template, "/api/v1/checkout/sessions/{sessionId}");
  assert.equal(ctrlFile.call_sites.length, 2);
  assert.equal(ctrlFile.call_sites[0].client_library, "fetch");
  assert.equal(ctrlFile.call_sites[0].target_url_or_path, "https://payments.internal/api/v1/payments");
  assert.equal(ctrlFile.call_sites[1].client_library, "nestjs-http-service");
  assert.equal(ctrlFile.call_sites[1].confidence, "MEDIUM");
});

test("extracts Express routes with app.use prefix composition and axios calls", () => {
  const results = extractTypeScriptFiles([
    {
      path: "src/routes.ts",
      content: `
        const router = express.Router();
        app.use("/api/v1/orders", router);
        router.get("/:orderId", (req, res) => res.json({}));
        router.delete("/:orderId", async (req, res) => {
          await axios.post("https://audit.internal/events");
          res.status(204).send();
        });
      `,
    },
  ]);

  assert.equal(results[0].status, "PARSED");
  assert.equal(results[0].endpoints.length, 2);
  assert.equal(results[0].endpoints[0].route_template, "/api/v1/orders/{orderId}");
  assert.equal(results[0].endpoints[1].http_method, "DELETE");
  assert.equal(results[0].call_sites[0].client_library, "axios");
});

test("never executes scanned TypeScript code and isolates malformed syntax", () => {
  const results = extractTypeScriptFiles([
    {
      path: "src/adversarial.ts",
      content: `
        process.exit(99);
        throw new Error("must never execute");
      `,
    },
    {
      path: "src/broken.ts",
      content: `export class Broken { @Get(`,
    },
  ]);

  assert.equal(results[0].status, "PARSED");
  assert.equal(results[1].status, "FAILED");
  assert.ok(results[1].warnings.some((w) => w.code === "TS_SYNTAX_ERROR"));
});
