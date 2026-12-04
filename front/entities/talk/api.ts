import {
  apiFetch,
  type BackendPagedResultTalkResponse,
  type BackendTalk,
  type BackendTalkFilterOptions,
  type BackendTalkResponse,
  type BackendTalkReviewResponse,
  type PagedResult,
  type PaginationParams,
} from "@/shared/api";
import { TALK_REVIEW_FALLBACK_ERROR, type ApiErrorResponse, type TalkData, type TalkReviewRequest } from "./model";

/** Erreur renvoyée par le back avec un message fonctionnel, affichable tel quel à l'utilisateur. */
export class TalkReviewApiError extends Error {}

/**
 * Ne fait que totaliser le payload : le contrat déclare tous les champs optionnels, faute
 * d'annotations `@Schema(required = true)` sur les modèles Java.
 */
export function mapBackendToFrontend(t: BackendTalkResponse): TalkData {
  return {
    id: t.id ?? "",
    title: t.title ?? "",
    description: t.description ?? "",
    speakers: t.speakers ?? [],
    office: t.office ?? "",
    conference: t.conference ?? null,
    status: t.status ?? "PLANNED",
    visibility: t.visibility ?? "PRIVATE",
    format: t.format ?? "",
    date: t.date ?? "",
    language: t.language ?? "",
    notes: t.notes ?? "",
    slides: t.slides ?? "",
    replay: t.replay ?? "",
    audience: t.audience ?? null,
    canEdit: t.canEdit === true,
  };
}

const toPayload = (t: TalkData): BackendTalk => ({
  id: t.id,
  title: t.title,
  description: t.description,
  speakers: t.speakers,
  office: t.office,
  conference: t.conference ?? undefined,
  status: t.status,
  visibility: t.visibility,
  format: t.format,
  date: t.date,
  language: t.language,
  notes: t.notes,
  slides: t.slides,
  replay: t.replay,
  audience: t.audience ?? undefined,
});

export const talkApi = {
  getFilterOptions: async (): Promise<BackendTalkFilterOptions> => {
    const response = await apiFetch("/talks/filter-options");
    if (!response.ok) throw new Error("Failed to fetch talk filter options");
    return response.json();
  },
  getTalk: async (id: string): Promise<TalkData> => {
    const res = await apiFetch(`/talks/${encodeURIComponent(id)}`);
    if (!res.ok) throw new Error("Failed to fetch detail");
    return mapBackendToFrontend(await res.json());
  },
  getTalks: async (params?: PaginationParams): Promise<PagedResult<TalkData>> => {
    const searchParams = new URLSearchParams();
    if (params?.page !== undefined) searchParams.set("page", String(params.page));
    if (params?.pageSize !== undefined) searchParams.set("pageSize", String(params.pageSize));
    if (params?.status && params.status !== "All") searchParams.set("status", params.status);
    if (params?.q) searchParams.set("q", params.q);
    if (params?.office) searchParams.set("office", params.office);
    if (params?.personal) searchParams.set("personal", "true");
    if (params?.filters?.length) searchParams.set("filters", JSON.stringify(params.filters));
    const qs = searchParams.toString();
    const res = await apiFetch(`/talks${qs ? `?${qs}` : ""}`);
    if (!res.ok) throw new Error("Failed to fetch talks");
    const data: BackendPagedResultTalkResponse | BackendTalkResponse[] = await res.json();
    if (Array.isArray(data)) {
      return {
        items: data.map(mapBackendToFrontend),
        total: data.length,
        page: 0,
        pageSize: data.length,
        totalPages: 1,
      };
    }
    return {
      items: (data.items ?? []).map(mapBackendToFrontend),
      total: data.total ?? 0,
      page: data.page ?? 0,
      pageSize: data.pageSize ?? 25,
      totalPages: data.totalPages ?? 0,
    };
  },
  createTalk: async (talk: TalkData): Promise<TalkData> => {
    const res = await apiFetch("/talks", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(toPayload(talk)),
    });
    if (!res.ok) throw new Error("Failed to create talk");
    return mapBackendToFrontend(await res.json());
  },
  updateTalk: async (talk: TalkData): Promise<TalkData> => {
    const res = await apiFetch(`/talks/${talk.id}`, {
      method: "PUT",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(toPayload(talk)),
    });
    if (!res.ok) throw new Error("Failed to update talk");
    return mapBackendToFrontend(await res.json());
  },
  deleteTalk: async (id: string): Promise<void> => {
    const res = await apiFetch(`/talks/${id}`, { method: "DELETE" });
    if (!res.ok) throw new Error("Failed to delete talk");
  },
  reviewTalk: async (payload: TalkReviewRequest): Promise<BackendTalkReviewResponse> => {
    const response = await apiFetch("/talks/review", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(payload),
    });
    if (!response.ok) {
      const errorData: Partial<ApiErrorResponse> | null = await response.json().catch(() => null);
      throw new TalkReviewApiError(errorData?.message || TALK_REVIEW_FALLBACK_ERROR);
    }
    return await response.json();
  },
};
