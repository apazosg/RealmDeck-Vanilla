import { routeAssistant, type AssistantRequest, type AssistantResponse } from "../../src/assistant.js";
export const config = { api: { bodyParser: false } };
export default async function handler(req: AssistantRequest, res: AssistantResponse): Promise<void> {
  await routeAssistant("webhook", req, res);
}
