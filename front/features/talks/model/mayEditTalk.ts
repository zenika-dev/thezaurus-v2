import type { TalkData } from "@/entities/talk";

export function mayEditTalk(talk: TalkData, email?: string | null, roles: readonly string[] = []) {
  const normalizedEmail = email?.trim().toLowerCase();
  return roles.includes("ADMIN") || roles.includes("DT") ||
    (roles.includes("CONSULTANT") && !!normalizedEmail && talk.speakers.some(
      speaker => speaker.email?.trim().toLowerCase() === normalizedEmail));
}
