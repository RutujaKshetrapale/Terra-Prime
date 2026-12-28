import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import App from "./App";

describe("App Stage 1 Foundation", () => {
  it("renders TERRA PRIME workspace heading and stage badge", () => {
    render(<App />);
    expect(screen.getByText("TERRA PRIME")).toBeInTheDocument();
    expect(screen.getByText("Stage 1 Foundation")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /Probe Local Services/i })).toBeInTheDocument();
  });
});
