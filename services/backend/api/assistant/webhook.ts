import { handleKofiWebhook, type KofiRequest } from "../../src/assistant-kofi.js";
import { routeAssistant, type AssistantResponse } from "../../src/assistant.js";
export const config = { api: { bodyParser: false } };
export default async function handler(req: KofiRequest & { url?: string }, res: AssistantResponse): Promise<void> {
  const { pathname, searchParams } = new URL(req.url ?? "/", "http://localhost");
  if (pathname === "/api/assistant/kofi-webhook" || searchParams.get("provider") === "kofi") {
    await handleKofiWebhook(req, res);
    return;
  }
  await routeAssistant("webhook", req, res);
}
