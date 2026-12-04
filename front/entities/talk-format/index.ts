import { useQuery } from "@tanstack/react-query";
import { apiFetch, type BackendDraft, type BackendEntry, type BackendScope, type BackendTalkFormat } from "@/shared/api";

export type FormatScope = BackendScope;
export type FormatDraft = Required<BackendDraft>;
export type TalkFormat = Required<BackendTalkFormat>;
export type FormatUsage = Required<Omit<BackendEntry, "format">> & { format: TalkFormat };

export const formatScopes: Record<FormatScope, string> = {
  DEFAULT: "Disponible par défaut",
  CONFERENCE_ONLY: "Sur autorisation de la conférence",
};

export const formatQueryKey = ["talk-formats"] as const;
export const formatUsageQueryKey = [...formatQueryKey, "usage"] as const;

export async function formatRequest<T>(path: string, method = "GET", data?: unknown): Promise<T> {
  const response = await apiFetch(path, {
    method,
    headers: data ? { "Content-Type": "application/json" } : undefined,
    body: data ? JSON.stringify(data) : undefined,
  });
  if (response.status === 409) throw new Error("Ce libellé est déjà utilisé.");
  if (!response.ok) throw new Error("Impossible de charger ou d’enregistrer les formats.");
  return response.json();
}

export function useTalkFormats(enabled = true) {
  return useQuery({
    queryKey: formatQueryKey,
    queryFn: () => formatRequest<TalkFormat[]>("/talk-formats"),
    enabled,
  });
}

export function eligibleTalkFormats(formats: TalkFormat[], acceptedIds: string[] = []) {
  return formats.filter(format => !format.archived
    && (acceptedIds.length ? acceptedIds.includes(format.id) : format.scope === "DEFAULT"));
}
