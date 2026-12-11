import { handleRequest } from "./routes";
import { runRefresh } from "./pipeline";
import type { Env } from "./types";

export default {
  fetch(req: Request, env: Env): Promise<Response> {
    return handleRequest(req, env);
  },
  scheduled(event: ScheduledController, env: Env, ctx: ExecutionContext): void {
    ctx.waitUntil(runRefresh(env, { cron: event.cron, now: new Date(event.scheduledTime) }).then(() => undefined, (e) => console.error("refresh failed", String(e))));
  },
};
