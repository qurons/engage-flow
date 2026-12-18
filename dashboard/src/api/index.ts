import type { ApiClient } from "./client";
import { HttpApiClient } from "./http";
import { MockApiClient } from "./mock/MockApiClient";
import { session } from "../lib/session";

export type { ApiClient } from "./client";
export { ApiError } from "./errors";

export const apiMode: "mock" | "http" = import.meta.env.VITE_API_MODE === "http" ? "http" : "mock";

export function createApiClient(): ApiClient {
  if (apiMode === "http") {
    return new HttpApiClient({
      getAccessToken: session.getAccessToken,
      getOrganizationId: session.getOrganizationId,
      onUnauthorized: () => {
        session.setAccessToken(null);
        window.location.reload();
      },
    });
  }
  return new MockApiClient();
}
