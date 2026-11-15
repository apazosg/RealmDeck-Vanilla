import { routeAssistant, type AssistantRequest, type AssistantResponse } from "../../src/assistant.js";
export default async function handler(req: AssistantRequest, res: AssistantResponse): Promise<void> {
  await routeAssistant("requests", req, res);
}
